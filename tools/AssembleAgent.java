import java.nio.file.*;
import java.util.jar.*;
import java.util.zip.*;
import org.objectweb.asm.*;
import org.objectweb.asm.commons.*;

/** 离线构建：把 ASM 移到私有包名，避免与 Lucanet 自带 ASM/模块发生冲突。 */
public final class AssembleAgent {
    public static void main(String[] args) throws Exception {
        Path classes = Path.of(args[0]);
        Manifest manifest = new Manifest();
        Attributes a = manifest.getMainAttributes();
        a.putValue("Manifest-Version", "1.0");
        a.putValue("Premain-Class", "cn.lucanet.enhancement.exit.ExitAgent");
        a.putValue("Can-Retransform-Classes", "true");
        a.putValue("Implementation-Version", args[4]);
        a.putValue("Enhancement-Hot-Protocol", "1");
        Remapper remapper = new Remapper() {
            public String map(String name) {
                return name.startsWith("org/objectweb/asm/")
                        ? name.replace("org/objectweb/asm/", "cn/lucanet/enhancement/internal/asm/") : name;
            }
        };
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(Path.of(args[2])), manifest);
             ZipFile asm = new ZipFile(args[1]);
             ZipFile jna = new ZipFile(args[6]);
             var files = Files.walk(classes)) {
            for (Path path : files.filter(p -> p.startsWith(classes.resolve("cn")) && p.toString().endsWith(".class")).toArray(Path[]::new)) {
                add(out, classes.relativize(path).toString().replace('\\','/'), Files.readAllBytes(path), remapper);
            }
            for (ZipEntry entry : java.util.Collections.list(asm.entries())) {
                if (entry.getName().startsWith("org/objectweb/asm/") && entry.getName().endsWith(".class")) {
                    add(out, remapper.map(entry.getName().substring(0, entry.getName().length()-6))+".class",
                            asm.getInputStream(entry).readAllBytes(), remapper);
                }
            }
            for (ZipEntry entry : java.util.Collections.list(jna.entries())) {
                String name=entry.getName();
                if(!entry.isDirectory()&&(name.startsWith("com/sun/jna/")||name.equals("META-INF/LICENSE"))) {
                    String target=name.equals("META-INF/LICENSE")?"META-INF/JNA-UPSTREAM-LICENSE.txt":name;
                    out.putNextEntry(new JarEntry(target));
                    jna.getInputStream(entry).transferTo(out);
                    out.closeEntry();
                }
            }
            try(var licenses=Files.list(Path.of(args[3]).getParent())) {
                for(Path license:licenses.filter(p->p.toString().endsWith(".txt")).toArray(Path[]::new))
                    resource(out,"META-INF/"+license.getFileName(),license);
            }
            Path resources=Path.of(args[5]);
            try(var assets=Files.walk(resources)) {
                for(Path path:assets.filter(Files::isRegularFile).toArray(Path[]::new))
                    resource(out,resources.relativize(path).toString().replace('\\','/'),path);
            }
        }
    }
    private static void resource(JarOutputStream out,String name,Path path)throws Exception {
        out.putNextEntry(new JarEntry(name));out.write(Files.readAllBytes(path));out.closeEntry();
    }
    private static void add(JarOutputStream out, String name, byte[] bytes, Remapper remapper) throws Exception {
        ClassWriter writer = new ClassWriter(0);
        new ClassReader(bytes).accept(new ClassRemapper(writer, remapper), 0);
        out.putNextEntry(new JarEntry(name)); out.write(writer.toByteArray()); out.closeEntry();
    }
}
