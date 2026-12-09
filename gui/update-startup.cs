using System;
using System.ComponentModel;
using System.Diagnostics;
using System.IO;
using System.IO.Pipes;
using System.Runtime.InteropServices;
using System.Threading.Tasks;
using Microsoft.Win32.SafeHandles;

// 每次启动使用独立管道，双方核实实际进程 PID。只有成功显示主界面的候选进程可确认就绪。
internal sealed class UpdateStartupSession : IDisposable {
    internal const string PipeVariable = "LUCANET_ENHANCEMENT_UPDATE_PIPE";
    internal const string OwnerVariable = "LUCANET_ENHANCEMENT_UPDATE_OWNER";
    private readonly NamedPipeClientStream pipe;
    private UpdateStartupSession(NamedPipeClientStream pipe) { this.pipe = pipe; }

    [DllImport("kernel32.dll", SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool GetNamedPipeServerProcessId(SafePipeHandle pipe, out uint processId);
    [DllImport("kernel32.dll", SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    internal static extern bool GetNamedPipeClientProcessId(SafePipeHandle pipe, out uint processId);

    internal static UpdateStartupSession Connect() {
        string name = Environment.GetEnvironmentVariable(PipeVariable);
        string owner = Environment.GetEnvironmentVariable(OwnerVariable);
        Environment.SetEnvironmentVariable(PipeVariable, null);
        Environment.SetEnvironmentVariable(OwnerVariable, null);
        if (String.IsNullOrEmpty(name) && String.IsNullOrEmpty(owner)) return null;
        int expected;
        if (String.IsNullOrEmpty(name) || !name.StartsWith("LucanetEnhancement-", StringComparison.Ordinal) || !Int32.TryParse(owner, out expected))
            throw new IOException("更新启动凭据无效。");
        var connection = new NamedPipeClientStream(".", name, PipeDirection.InOut, PipeOptions.Asynchronous);
        try {
            connection.Connect(10000); uint actual;
            if (!GetNamedPipeServerProcessId(connection.SafePipeHandle, out actual) || actual != (uint)expected)
                throw new IOException("更新进程身份不匹配。");
            return new UpdateStartupSession(connection);
        } catch { connection.Dispose(); throw; }
    }

    // 由主窗体 Shown 调用；构造失败产生的错误对话框不会发送此确认。
    internal async Task ConfirmReadyAsync() {
        byte[] ready = { 1 }, committed = new byte[1];
        var deadline = Task.Delay(30000);
        var write = pipe.WriteAsync(ready, 0, 1);
        if (await Task.WhenAny(write, deadline) != write) throw new IOException("更新器确认超时。");
        await write;
        var read = pipe.ReadAsync(committed, 0, 1);
        if (await Task.WhenAny(read, deadline) != read || await read != 1 || committed[0] != 2)
            throw new IOException("更新器未完成提交，请重新打开管理器以恢复。");
    }
    public void Dispose() { pipe.Dispose(); }
}

internal sealed class UpdateManagerLaunch : IDisposable {
    private readonly UpdatePlan plan;
    private readonly RuntimeFileUpdate transaction;
    private NamedPipeServerStream pipe;
    private Process process;
    private bool committed;
    internal UpdateManagerLaunch(UpdatePlan plan, RuntimeFileUpdate transaction) { this.plan = plan; this.transaction = transaction; }

    internal void WaitForReady() {
        try {
            string name = "LucanetEnhancement-" + Guid.NewGuid().ToString("N");
            pipe = new NamedPipeServerStream(name, PipeDirection.InOut, 1, PipeTransmissionMode.Byte, PipeOptions.Asynchronous);
            var connected = Task.Factory.FromAsync(pipe.BeginWaitForConnection, pipe.EndWaitForConnection, null);
            var info = InPlaceUpdateInstaller.ManagerStartInfo(plan.Target, plan.LucanetHome, true);
            info.EnvironmentVariables[UpdateStartupSession.PipeVariable] = name;
            using (var current = Process.GetCurrentProcess()) info.EnvironmentVariables[UpdateStartupSession.OwnerVariable] = current.Id.ToString();
            process = Process.Start(info);
            if (process == null) throw new IOException("无法从原目录启动新版管理器。");
            transaction.RecordCandidate(process);
            var watch = Stopwatch.StartNew();
            Wait(connected, watch);
            uint client;
            if (!UpdateStartupSession.GetNamedPipeClientProcessId(pipe.SafePipeHandle, out client) || client != (uint)process.Id)
                throw new IOException("新版管理器启动确认来自其他进程。");
            byte[] ready = new byte[1];
            Task<int> received = pipe.ReadAsync(ready, 0, 1);
            Wait(received, watch);
            if (received.Result != 1 || ready[0] != 1 || process.HasExited)
                throw new IOException("新版管理器未成功初始化主界面。");
        } catch { Abort(); throw; }
    }
    private void Wait(Task task, Stopwatch watch) {
        while (!task.Wait(100)) {
            if (process.HasExited) throw new IOException("新版管理器启动后意外退出。");
            if (watch.ElapsedMilliseconds >= 20000) throw new IOException("新版管理器未确认主界面启动成功。");
        }
        task.GetAwaiter().GetResult();
    }
    internal void ConfirmCommit() {
        // 持久提交已完成。管道失败不能回滚已提交的文件；下次可直接打开完整新版。
        committed = true;
        pipe.WriteByte(2); pipe.Flush();
    }
    internal void Abort() {
        if (process == null) return;
        try {
            if (!process.HasExited) {
                process.Kill();
                if (!process.WaitForExit(5000)) throw new IOException("新版管理器仍在退出，恢复备份已保留。");
            }
        } catch (InvalidOperationException) { if (!process.HasExited) throw; }
        catch (Win32Exception) { if (!process.HasExited) throw; }
    }
    public void Dispose() {
        try { if (!committed) Abort(); }
        finally { if (pipe != null) pipe.Dispose(); if (process != null) process.Dispose(); }
    }
}
