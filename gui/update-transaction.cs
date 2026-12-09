using System;
using System.Collections.Generic;
using System.ComponentModel;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Text;
using System.Text.RegularExpressions;
using System.Web.Script.Serialization;

internal sealed class UpdateJournal {
    public int Format { get; set; }
    public string Target { get; set; }
    public string State { get; set; }
    public string LucanetHome { get; set; }
    public Dictionary<string, string> Previous { get; set; }
    public Dictionary<string, string> Next { get; set; }
    public int CandidateId { get; set; }
    public long CandidateStarted { get; set; }
}

internal sealed class RuntimeFileUpdate : IDisposable {
    private readonly UpdatePlan plan;
    private readonly string stage;
    private UpdateJournal journal;
    internal bool Restored { get; private set; }
    internal string StageDirectory { get { return stage; } }

    internal RuntimeFileUpdate(UpdatePlan plan) {
        this.plan = plan;
        stage = Path.Combine(plan.Target, ".enhancement-update-" + Guid.NewGuid().ToString("N"));
        Restored = true;
    }
    private RuntimeFileUpdate(string stage, UpdateJournal journal) {
        this.stage = stage; this.journal = journal;
        Restored = journal == null || journal.State == "Preparing" || journal.State == "Prepared" || journal.State == "RolledBack";
    }

    internal void Stage() {
        InPlaceUpdateInstaller.ValidateSource(plan);
        Directory.CreateDirectory(stage);
        journal = new UpdateJournal { Format = 1, Target = plan.Target, State = "Preparing", LucanetHome = plan.LucanetHome, Next = plan.Hashes };
        Save(); // 在复制备份前落盘，区分尚未替换的本版事务与没有记录的旧版遗留备份。
        var previous = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        foreach (string name in InPlaceUpdateInstaller.RuntimeFiles) {
            string destination = InPlaceUpdateInstaller.RuntimePath(Path.Combine(stage, "new"), name);
            UpdateRuntime.CopyDurable(InPlaceUpdateInstaller.RuntimePath(plan.Source, name), destination);
            if (InPlaceUpdateInstaller.Hash(destination) != plan.Hashes[name]) throw new InvalidDataException("暂存文件校验失败：" + name);
            string target = InPlaceUpdateInstaller.RuntimePath(plan.Target, name);
            if (Directory.Exists(target) || (File.Exists(target) && (File.GetAttributes(target) & FileAttributes.ReadOnly) != 0))
                throw new IOException("更新目标不可写：" + target);
            if (File.Exists(target)) {
                string backup = InPlaceUpdateInstaller.RuntimePath(Path.Combine(stage, "old"), name);
                UpdateRuntime.CopyDurable(target, backup);
                previous.Add(name, InPlaceUpdateInstaller.Hash(backup));
                if (InPlaceUpdateInstaller.Hash(target) != previous[name]) throw new IOException("准备更新时原文件已改变：" + name);
            } else previous.Add(name, null);
        }
        journal.Previous = previous;
        SetState("Prepared");
    }

    internal void Apply(Action launch, Action stopCandidate = null) {
        if (journal == null || journal.State != "Prepared") throw new InvalidOperationException("更新文件尚未暂存。");
        try {
            foreach (string name in InPlaceUpdateInstaller.RuntimeFiles) {
                string target = InPlaceUpdateInstaller.RuntimePath(journal.Target, name);
                string actual = File.Exists(target) ? InPlaceUpdateInstaller.Hash(target) : null;
                if (actual != journal.Previous[name]) throw new IOException("原插件文件已被其他程序改变，已停止更新：" + name);
            }
            SetState("Applying"); Restored = false;
            // EXE 必须第一个替换：发生中断后，用户重新打开的程序包含恢复入口。
            // 原文件已有持久备份，Replace 不产生目标 EXE 暂时不存在的窗口。
            foreach (string name in InPlaceUpdateInstaller.RuntimeFiles) {
                string candidate = InPlaceUpdateInstaller.RuntimePath(Path.Combine(stage, "new"), name);
                if (InPlaceUpdateInstaller.Hash(candidate) != journal.Next[name]) throw new InvalidDataException("暂存文件已改变：" + name);
                string target = InPlaceUpdateInstaller.RuntimePath(journal.Target, name);
                Directory.CreateDirectory(Path.GetDirectoryName(target));
                UpdateRuntime.Replace(candidate, target);
            }
            launch();
            SetState("Committed");
        } catch (Exception failure) {
            try {
                if (stopCandidate != null) stopCandidate();
                if (journal.State != "Prepared") Rollback();
            } catch (Exception recovery) {
                throw new IOException("恢复尚未完成，请关闭占用文件的程序后重新打开 enhancement.exe 继续恢复。备份保留在：" + stage,
                    new AggregateException(failure, recovery));
            }
            throw new IOException("已保留或恢复原插件文件。" + failure.Message, failure);
        }
    }

    internal void RecordCandidate(Process process) {
        journal.CandidateId = process.Id; journal.CandidateStarted = process.StartTime.ToUniversalTime().Ticks; Save();
    }

    private void Rollback() {
        // 每次恢复都从不可变备份复制，恢复自身被中断也不会消耗唯一备份。
        SetState("RollingBack");
        foreach (string name in InPlaceUpdateInstaller.RuntimeFiles.Reverse()) {
            string target = InPlaceUpdateInstaller.RuntimePath(journal.Target, name);
            string expected = journal.Previous[name];
            string actual = File.Exists(target) ? InPlaceUpdateInstaller.Hash(target) : null;
            if (actual == expected) continue;
            if (expected == null) {
                if (actual != journal.Next[name]) throw new IOException("待恢复文件被其他程序改变：" + name);
                File.Delete(target); continue;
            }
            string backup = InPlaceUpdateInstaller.RuntimePath(Path.Combine(stage, "old"), name);
            if (InPlaceUpdateInstaller.Hash(backup) != expected) throw new InvalidDataException("恢复备份校验失败：" + name);
            string replacement = InPlaceUpdateInstaller.RuntimePath(Path.Combine(stage, "restore"), name);
            UpdateRuntime.CopyDurable(backup, replacement);
            if (InPlaceUpdateInstaller.Hash(replacement) != expected) throw new InvalidDataException("恢复文件校验失败：" + name);
            Directory.CreateDirectory(Path.GetDirectoryName(target));
            UpdateRuntime.Replace(replacement, target);
        }
        SetState("RolledBack"); Restored = true;
    }

    private void SetState(string state) {
        string previous = journal.State; journal.State = state;
        try { Save(); } catch { journal.State = previous; throw; }
    }
    private void Save() {
        string target = InPlaceUpdateInstaller.RuntimePath(stage, "transaction.json");
        string temporary = InPlaceUpdateInstaller.RuntimePath(stage, "transaction.tmp");
        byte[] bytes = Encoding.UTF8.GetBytes(new JavaScriptSerializer().Serialize(journal));
        using (var stream = new FileStream(temporary, FileMode.Create, FileAccess.Write, FileShare.None)) {
            stream.Write(bytes, 0, bytes.Length); stream.Flush(true);
        }
        UpdateRuntime.Replace(temporary, target);
    }

    internal static string[] PendingDirectories(string target) {
        return Directory.GetDirectories(target, ".enhancement-update-*")
            .Where(path => Regex.IsMatch(Path.GetFileName(path), @"^\.enhancement-update-[0-9a-f]{32}$")).ToArray();
    }
    private static RuntimeFileUpdate Open(string directory, string target) {
        InPlaceUpdateInstaller.EnsureNoLinks(directory);
        string path = InPlaceUpdateInstaller.RuntimePath(directory, "transaction.json");
        if (!File.Exists(path)) {
            string old = InPlaceUpdateInstaller.RuntimePath(directory, "old");
            if (Directory.Exists(old) && Directory.GetFileSystemEntries(old).Length != 0)
                throw new InvalidDataException("发现缺少恢复记录的旧更新备份，已保留，请先从中确认并恢复旧文件：" + directory);
            return new RuntimeFileUpdate(directory, null);
        }
        if (new FileInfo(path).Length > 65536) throw new InvalidDataException("更新恢复记录过大，备份已保留：" + directory);
        var record = new JavaScriptSerializer().Deserialize<UpdateJournal>(File.ReadAllText(path));
        if (record == null || record.Format != 1 ||
            !String.Equals(record.Target, InPlaceUpdateInstaller.FullDirectory(target), StringComparison.OrdinalIgnoreCase) ||
            !new[] { "Preparing", "Prepared", "Applying", "RollingBack", "Committed", "RolledBack" }.Contains(record.State))
            throw new InvalidDataException("更新恢复记录无效，备份已保留：" + directory);
        foreach (var hashes in new[] { record.Previous, record.Next }) {
            if (hashes == null && record.State == "Preparing" && record.Next != null) continue;
            if (hashes == null || hashes.Count != InPlaceUpdateInstaller.RuntimeFiles.Length ||
                InPlaceUpdateInstaller.RuntimeFiles.Any(name => !hashes.ContainsKey(name) ||
                    (hashes[name] == null ? hashes == record.Next : !Regex.IsMatch(hashes[name], "^[0-9A-F]{64}$"))))
                throw new InvalidDataException("更新恢复清单无效，备份已保留：" + directory);
        }
        return new RuntimeFileUpdate(directory, record);
    }

    // 在安装目录锁内调用。只清理已完成/尚未开始替换的事务，返回是否需要外部恢复进程。
    internal static bool NeedsRecovery(string target) {
        bool pending = false;
        foreach (string directory in PendingDirectories(target)) {
            using (var transaction = Open(directory, target)) {
                if (transaction.journal != null && (transaction.journal.State == "Applying" || transaction.journal.State == "RollingBack")) pending = true;
            }
        }
        return pending;
    }
    internal static string RecoverPending(string target) {
        string home = null;
        foreach (string directory in PendingDirectories(target)) {
            using (var transaction = Open(directory, target)) {
                if (transaction.journal == null || transaction.journal.State == "Preparing" || transaction.journal.State == "Prepared" || transaction.journal.State == "Committed" || transaction.journal.State == "RolledBack") continue;
                home = transaction.journal.LucanetHome;
                StopOwnedCandidate(transaction.journal);
                transaction.Rollback();
            }
        }
        return home;
    }
    private static void StopOwnedCandidate(UpdateJournal record) {
        if (record.CandidateId <= 0) return;
        Process candidate;
        try { candidate = Process.GetProcessById(record.CandidateId); } catch (ArgumentException) { return; }
        using (candidate) {
            try {
                if (candidate.HasExited) return;
                if (candidate.StartTime.ToUniversalTime().Ticks != record.CandidateStarted) return;
                var module = candidate.MainModule;
                if (module == null || !String.Equals(module.FileName, InPlaceUpdateInstaller.RuntimePath(record.Target, "enhancement.exe"), StringComparison.OrdinalIgnoreCase)) return;
                candidate.Kill();
                if (!candidate.WaitForExit(5000)) throw new IOException("本次更新启动的管理器仍在退出，请稍后重新打开。");
            } catch (InvalidOperationException) { if (!candidate.HasExited) throw; }
            catch (Win32Exception) { if (!candidate.HasExited) throw; }
        }
    }
    public void Dispose() {
        if (journal != null && (journal.State == "Applying" || journal.State == "RollingBack")) return;
        if (!Directory.Exists(stage)) return;
        try { DeleteStage(stage); } catch (IOException) { } catch (UnauthorizedAccessException) { }
    }
    private static void DeleteStage(string directory) {
        InPlaceUpdateInstaller.EnsureNoLinks(directory);
        foreach (string child in Directory.GetDirectories(directory)) DeleteStage(child);
        foreach (string file in Directory.GetFiles(directory)) { InPlaceUpdateInstaller.EnsureNoLinks(file); File.Delete(file); }
        Directory.Delete(directory);
    }
}
