using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Text;

internal static class UpdateRuntime {
    internal static readonly string[] RequiredClasses = {
        "cn/lucanet/enhancement/exit/ExitAgent.class",
        "cn/lucanet/enhancement/exit/RuntimeModule.class",
        "cn/lucanet/enhancement/internal/asm/ClassReader.class"
    };

    internal static Version ExeVersion(string path) {
        return GitHubUpdateService.ParseVersion(FileVersionInfo.GetVersionInfo(path).ProductVersion);
    }

    internal static Version JarVersion(string path, bool validateRuntime = true) {
        using (var zip = ZipFile.OpenRead(path)) {
            var entry = zip.GetEntry("META-INF/MANIFEST.MF");
            if (entry == null || entry.Length > 65536) throw new InvalidDataException("增强 JAR 缺少有效的版本清单。");
            var attributes = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
            using (var reader = new StreamReader(entry.Open(), Encoding.UTF8)) {
                string line, key = null; int total = 0;
                while ((line = reader.ReadLine()) != null && line.Length != 0) {
                    total += line.Length;
                    if (total > 65536) throw new InvalidDataException("增强 JAR 的版本清单过大。");
                    if (line[0] == ' ' && key != null) { attributes[key] += line.Substring(1); continue; }
                    int colon = line.IndexOf(": ", StringComparison.Ordinal);
                    if (colon < 1) throw new InvalidDataException("增强 JAR 的版本清单格式无效。");
                    key = line.Substring(0, colon);
                    if (attributes.ContainsKey(key)) throw new InvalidDataException("增强 JAR 的版本清单包含重复字段。");
                    attributes.Add(key, line.Substring(colon + 2));
                }
            }
            string version, agent;
            if (!attributes.TryGetValue("Implementation-Version", out version) ||
                !attributes.TryGetValue("Premain-Class", out agent) || agent != "cn.lucanet.enhancement.exit.ExitAgent")
                throw new InvalidDataException("增强 JAR 缺少版本号或有效的 Agent 入口。");
            foreach (string name in validateRuntime ? RequiredClasses : new string[0]) {
                var type = zip.GetEntry(name);
                if (type == null || type.Length < 4) throw new InvalidDataException("增强 JAR 缺少运行类：" + name);
                using (var input = type.Open()) {
                    if (input.ReadByte() != 0xca || input.ReadByte() != 0xfe || input.ReadByte() != 0xba || input.ReadByte() != 0xbe)
                        throw new InvalidDataException("增强 JAR 的运行类无效：" + name);
                }
            }
            return GitHubUpdateService.ParseVersion(version);
        }
    }

    internal static void ValidatePackage(string root, string version) {
        Version expected = GitHubUpdateService.ParseVersion(version);
        Version exe = ExeVersion(InPlaceUpdateInstaller.RuntimePath(root, "enhancement.exe"));
        Version jar = JarVersion(InPlaceUpdateInstaller.RuntimePath(root, "dist/client-enhancement.jar"));
        if (exe != expected || jar != expected)
            throw new InvalidDataException("更新包版本不一致：发布 v" + version + "，管理器 " + exe + "，增强 JAR " + jar + "。请重新构建并发布完整运行包。");
    }

    // 必须在取得安装目录锁之后调用，不能使用已打开窗口的编译期版本代替磁盘版本。
    internal static void RequireUpgrade(UpdatePlan plan) {
        Version candidate = GitHubUpdateService.ParseVersion(plan.Version);
        foreach (Version current in new[] {
            ExeVersion(InPlaceUpdateInstaller.RuntimePath(plan.Target, "enhancement.exe")),
            JarVersion(InPlaceUpdateInstaller.RuntimePath(plan.Target, "dist/client-enhancement.jar"), false)
        }) {
            if (candidate <= current) throw new InvalidDataException("原插件目录已有相同或更高版本 " + current + "，已停止安装 v" + plan.Version + "。请重新打开管理器并检查更新。");
        }
    }

    internal static void CopyDurable(string source, string target) {
        Directory.CreateDirectory(Path.GetDirectoryName(target));
        using (var input = File.OpenRead(source))
        using (var output = new FileStream(target, FileMode.Create, FileAccess.Write, FileShare.None)) {
            input.CopyTo(output); output.Flush(true);
        }
    }

    internal static void Replace(string candidate, string target) {
        if (File.Exists(target)) File.Replace(candidate, target, null);
        else File.Move(candidate, target);
    }
}
