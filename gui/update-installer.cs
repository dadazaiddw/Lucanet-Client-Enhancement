using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Security.Cryptography;
using System.Threading;
using System.Threading.Tasks;
using System.Web.Script.Serialization;
using System.Windows.Forms;

internal interface IUpdateInstaller {
    Task StartAsync(string source, string version, string lucanetHome);
}

internal sealed class UpdatePlan {
    public string Source { get; set; }
    public string Target { get; set; }
    public string Version { get; set; }
    public string LucanetHome { get; set; }
    public int ParentId { get; set; }
    public long ParentStarted { get; set; }
    public string ReadyEvent { get; set; }
    public string CommitEvent { get; set; }
    public Dictionary<string, string> Hashes { get; set; }
}

// 更新器内嵌在管理器中，运行时复制到独立缓存；交付包无需增加 EXE 或脚本。
internal sealed class InPlaceUpdateInstaller : IUpdateInstaller {
    internal static readonly string[] RuntimeFiles = { "enhancement.exe", "install.ps1", "resolve-lucanet-jdk.ps1",
        "tools/gui-core.ps1", "tools/gui-service.ps1", "dist/client-enhancement.jar" };
    private readonly string workerRoot;
    internal InPlaceUpdateInstaller(string workerRoot = null) {
        this.workerRoot = workerRoot ?? Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Lucanet", "ClientEnhancement", "updates");
    }

    public Task StartAsync(string source, string version, string lucanetHome) {
        return Task.Run(delegate {
            var plan = CreatePlan(source, Path.GetDirectoryName(Application.ExecutablePath), version);
            plan.LucanetHome = lucanetHome;
            StartWorker(plan, workerRoot, false);
        });
    }

    private static void StartWorker(UpdatePlan plan, string workerRoot, bool recovery) {
            using (var parent = Process.GetCurrentProcess()) { plan.ParentId = parent.Id; plan.ParentStarted = parent.StartTime.ToUniversalTime().Ticks; }
            string worker = Path.Combine(workerRoot, "installer-" + Guid.NewGuid().ToString("N"));
            EnsureNoLinks(worker);
            Directory.CreateDirectory(worker);
            string helper = Path.Combine(worker, "updater.exe");
            File.Copy(Application.ExecutablePath, helper);
            plan.ReadyEvent = "Local\\LucanetEnhancementUpdate-" + Guid.NewGuid().ToString("N");
            plan.CommitEvent = plan.ReadyEvent + "-commit";
            string planFile = Path.Combine(worker, recovery ? "recovery.json" : "update.json");
            File.WriteAllText(planFile, new JavaScriptSerializer().Serialize(plan));
            using (var ready = new EventWaitHandle(false, EventResetMode.ManualReset, plan.ReadyEvent))
            using (var commit = new EventWaitHandle(false, EventResetMode.ManualReset, plan.CommitEvent))
            using (var process = Process.Start(new ProcessStartInfo(helper) {
                Arguments = (recovery ? "--recover-update " : "--apply-update ") + GuiData.Quote(planFile), WorkingDirectory = worker,
                UseShellExecute = false, CreateNoWindow = true, WindowStyle = ProcessWindowStyle.Hidden
            })) {
                if (process == null) throw new IOException("无法启动更新程序，当前版本保留。");
                var watch = Stopwatch.StartNew();
                while (watch.ElapsedMilliseconds < 20000) {
                    if (ready.WaitOne(100)) { commit.Set(); return; }
                    if (process.HasExited) {
                        string error = Path.Combine(worker, "error.txt");
                        throw new IOException(File.Exists(error) ? File.ReadAllText(error) : "更新程序未能就绪，当前版本保留。");
                    }
                }
                // 未交接则旧窗口不退出。更新器等待旧进程退出有独立上限，不会强制结束它。
                throw new IOException("更新准备超时，当前窗口保留，请稍后重试。");
            }
    }

    internal static UpdatePlan CreatePlan(string source, string target, string version) {
        var plan = new UpdatePlan { Source = FullDirectory(source), Target = FullDirectory(target), Version = version,
            Hashes = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase) };
        ValidateRoots(plan);
        foreach (string name in RuntimeFiles) {
            string file = RuntimePath(plan.Source, name);
            if (!File.Exists(file) || new FileInfo(file).Length == 0) throw new InvalidDataException("更新包缺少运行文件：" + name);
            plan.Hashes.Add(name, Hash(file));
        }
        ValidateSource(plan);
        return plan;
    }

    internal static void ValidateSource(UpdatePlan plan) {
        ValidateRoots(plan);
        if (plan.Hashes == null || plan.Hashes.Count != RuntimeFiles.Length) throw new InvalidDataException("更新文件清单不完整。");
        foreach (string name in RuntimeFiles) {
            string expected;
            if (!plan.Hashes.TryGetValue(name, out expected) || !String.Equals(Hash(RuntimePath(plan.Source, name)), expected, StringComparison.OrdinalIgnoreCase))
                throw new InvalidDataException("下载后的更新文件已改变，请重新下载：" + name);
        }
        UpdateRuntime.ValidatePackage(plan.Source, plan.Version);
    }

    private static void ValidateRoots(UpdatePlan plan) {
        if (plan == null || String.IsNullOrWhiteSpace(plan.Source) || String.IsNullOrWhiteSpace(plan.Target)) throw new InvalidDataException("更新目录无效。");
        plan.Source = FullDirectory(plan.Source); plan.Target = FullDirectory(plan.Target);
        if (IsWithin(plan.Source, plan.Target) || IsWithin(plan.Target, plan.Source)) throw new InvalidDataException("更新缓存与安装目录不能重叠。");
        EnsureNoLinks(plan.Source); EnsureNoLinks(plan.Target);
        if (!Directory.Exists(plan.Target) || !File.Exists(RuntimePath(plan.Target, "enhancement.exe")))
            throw new DirectoryNotFoundException("原插件目录不存在，已停止更新。");
    }

    internal static string FullDirectory(string path) { return Path.GetFullPath(path).TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar) + Path.DirectorySeparatorChar; }
    private static bool IsWithin(string path, string root) { return path.StartsWith(root, StringComparison.OrdinalIgnoreCase); }
    internal static string RuntimePath(string root, string name) {
        string path = Path.Combine(root, name.Replace('/', Path.DirectorySeparatorChar)); EnsureNoLinks(path); return path;
    }
    internal static void EnsureNoLinks(string path) {
        for (string cursor = Path.GetFullPath(path); !String.IsNullOrEmpty(cursor); cursor = Path.GetDirectoryName(cursor.TrimEnd(Path.DirectorySeparatorChar))) {
            if ((File.Exists(cursor) || Directory.Exists(cursor)) && (File.GetAttributes(cursor) & FileAttributes.ReparsePoint) != 0)
                throw new IOException("更新目录包含链接，请使用插件的实际文件夹：" + cursor);
        }
    }
    internal static string Hash(string path) {
        using (var sha = SHA256.Create()) using (var input = File.OpenRead(path)) return BitConverter.ToString(sha.ComputeHash(input)).Replace("-", "");
    }

    internal static int Run(string planFile) {
        bool parentExited = false; UpdatePlan plan = null; RuntimeFileUpdate transaction = null;
        string worker = AppDomain.CurrentDomain.BaseDirectory;
        try {
            if (!String.Equals(Path.GetFullPath(planFile), Path.Combine(worker, "update.json"), StringComparison.OrdinalIgnoreCase))
                throw new InvalidDataException("更新任务路径无效。");
            plan = new JavaScriptSerializer().Deserialize<UpdatePlan>(File.ReadAllText(planFile));
            ValidateSource(plan);
            using (var updateLock = LockTarget(plan.Target))
            using (var parent = Process.GetProcessById(plan.ParentId)) {
                ValidateParent(parent, plan);
                if (RuntimeFileUpdate.NeedsRecovery(plan.Target)) throw new IOException("存在未完成的更新，请重新打开管理器自动恢复后再试。");
                UpdateRuntime.RequireUpgrade(plan);
                using (transaction = new RuntimeFileUpdate(plan)) {
                    // 在旧窗口退出前完成权限检查和同卷暂存；无法准备时旧程序继续可用。
                    transaction.Stage();
                    WaitForParent(plan, parent);
                    parentExited = true;
                    using (var startup = new UpdateManagerLaunch(plan, transaction)) {
                        transaction.Apply(startup.WaitForReady, startup.Abort);
                        startup.ConfirmCommit();
                    }
                }
            }
            return 0;
        } catch (Exception e) {
            string message = e is UnauthorizedAccessException ? "没有写入原插件目录的权限，请以管理员身份重新打开后再更新。" : e.Message;
            try { File.WriteAllText(Path.Combine(worker, "error.txt"), message); } catch (IOException) { } catch (UnauthorizedAccessException) { }
            if (parentExited) {
                if (transaction != null && transaction.Restored) {
                    try { StartManager(plan.Target, plan.LucanetHome); } catch (Exception restart) { message += "\r\n旧管理器未能重启：" + restart.Message; }
                }
                MessageBox.Show("更新未完成：" + message, AppInfo.Name, MessageBoxButtons.OK, MessageBoxIcon.Error);
            }
            return 1;
        }
    }

    internal static FileStream LockTarget(string target) {
        return new FileStream(RuntimePath(target, ".enhancement-update.lock"), FileMode.OpenOrCreate, FileAccess.ReadWrite, FileShare.None, 1, FileOptions.DeleteOnClose);
    }
    private static void ValidateParent(Process parent, UpdatePlan plan) {
        if (parent.StartTime.ToUniversalTime().Ticks != plan.ParentStarted ||
            !String.Equals(parent.MainModule.FileName, RuntimePath(plan.Target, "enhancement.exe"), StringComparison.OrdinalIgnoreCase))
            throw new InvalidDataException("原管理器身份不匹配，已停止更新。");
    }
    private static void WaitForParent(UpdatePlan plan, Process parent) {
        using (var ready = EventWaitHandle.OpenExisting(plan.ReadyEvent))
        using (var commit = EventWaitHandle.OpenExisting(plan.CommitEvent)) {
            ready.Set();
            if (!commit.WaitOne(5000)) throw new IOException("原管理器未交接更新任务，未替换任何运行文件。");
        }
        if (!parent.WaitForExit(30000)) throw new IOException("原管理器未退出，未替换任何运行文件。");
    }

    // 普通启动先检查事务；恢复必须由独立副本执行，避免当前 EXE 占用恢复目标。
    internal static bool RecoverBeforeStartup(string[] args, string recoveryRoot = null) {
        string target = FullDirectory(AppDomain.CurrentDomain.BaseDirectory);
        if (RuntimeFileUpdate.PendingDirectories(target).Length == 0 && !File.Exists(RuntimePath(target, ".enhancement-update.lock"))) return false;
        bool pending;
        try { using (var updateLock = LockTarget(target)) pending = RuntimeFileUpdate.NeedsRecovery(target); }
        catch (IOException e) { throw new IOException("更新或恢复尚未结束，请稍后重新打开管理器。" + e.Message, e); }
        if (!pending) return false;
        var plan = new UpdatePlan { Target = target, LucanetHome = args.Length >= 2 && args[0] == "--directory" ? args[1] : null };
        StartWorker(plan, recoveryRoot ?? new InPlaceUpdateInstaller().workerRoot, true);
        return true;
    }
    internal static int RunRecovery(string planFile) {
        string worker = AppDomain.CurrentDomain.BaseDirectory;
        bool parentExited = false;
        try {
            if (!String.Equals(Path.GetFullPath(planFile), Path.Combine(worker, "recovery.json"), StringComparison.OrdinalIgnoreCase))
                throw new InvalidDataException("恢复任务路径无效。");
            var plan = new JavaScriptSerializer().Deserialize<UpdatePlan>(File.ReadAllText(planFile));
            if (plan == null || String.IsNullOrWhiteSpace(plan.Target)) throw new InvalidDataException("恢复目录无效。");
            plan.Target = FullDirectory(plan.Target); EnsureNoLinks(plan.Target);
            using (var updateLock = LockTarget(plan.Target))
            using (var parent = Process.GetProcessById(plan.ParentId)) {
                ValidateParent(parent, plan);
                WaitForParent(plan, parent); parentExited = true;
                string home = RuntimeFileUpdate.RecoverPending(plan.Target);
                if (String.IsNullOrWhiteSpace(plan.LucanetHome)) plan.LucanetHome = home;
            }
            StartManager(plan.Target, plan.LucanetHome);
            return 0;
        } catch (Exception e) {
            string message = "自动恢复未完成：" + e.Message;
            try { File.WriteAllText(Path.Combine(worker, "error.txt"), message); } catch (IOException) { } catch (UnauthorizedAccessException) { }
            if (parentExited) MessageBox.Show(message, AppInfo.Name, MessageBoxButtons.OK, MessageBoxIcon.Error);
            return 1;
        }
    }

    internal static ProcessStartInfo ManagerStartInfo(string target, string home, bool updated) {
        string arguments = String.IsNullOrWhiteSpace(home) ? "" : "--directory " + GuiData.Quote(home);
        if (updated) arguments += " --updated";
        return new ProcessStartInfo(RuntimePath(target, "enhancement.exe")) { Arguments = arguments, WorkingDirectory = target, UseShellExecute = false };
    }
    private static void StartManager(string target, string home) {
        using (var process = Process.Start(ManagerStartInfo(target, home, false)))
            if (process == null) throw new IOException("无法从原目录启动管理器。");
    }
}
