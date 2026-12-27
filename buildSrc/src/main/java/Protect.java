import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.objectweb.asm.*;
import org.objectweb.asm.commons.*;

public final class Protect extends Remapper {
  final Map<String, String> names = new TreeMap<>();

  private Protect() {
    super(Opcodes.ASM9);
  }

  public String map(String n) {
    return names.getOrDefault(n, n);
  }

  public String mapMethodName(String c, String n, String d) {
    return names.getOrDefault(c + "." + n + d, n);
  }

  public String mapFieldName(String c, String n, String d) {
    return names.getOrDefault(c + "." + n, n);
  }

  void scan(byte[] b) {
    var reader = new ClassReader(b);
    String c = reader.getClassName();
    // Public entry points and IslandPost API. Preserve record names for Gson, enum values and
    // callbacks.
    if (Set.of(
            "arch/client/Atlas",
            "arch/server/Archipelago",
            "arch/server/IslandNewsEvent",
            "arch/CoastChart")
        .contains(c.split("\\$")[0])) return;
    names.put(c, c.substring(0, c.lastIndexOf('/') + 1) + "z" + Integer.toString(names.size(), 36));
    reader.accept(
        new ClassVisitor(Opcodes.ASM9) {
          public FieldVisitor visitField(
              int access, String name, String desc, String signature, Object value) {
            if ((access & Opcodes.ACC_PRIVATE) != 0
                && reader.getSuperName() != null
                && !reader.getSuperName().equals("java/lang/Record"))
              names.put(c + "." + name, "_f" + Integer.toString(names.size(), 36));
            return null;
          }

          public MethodVisitor visitMethod(
              int access, String name, String desc, String signature, String[] exceptions) {
            if (!name.startsWith("<")
                && ((access & Opcodes.ACC_PRIVATE) != 0
                    || (access & (Opcodes.ACC_STATIC | Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED))
                        == Opcodes.ACC_STATIC))
              names.put(c + "." + name + desc, "_m" + Integer.toString(names.size(), 36));
            return null;
          }
        },
        ClassReader.SKIP_CODE);
  }

  byte[] rewrite(byte[] b) {
    ClassWriter cw = new ClassWriter(0);
    new ClassReader(b).accept(new ClassRemapper(cw, this), ClassReader.SKIP_DEBUG);
    return cw.toByteArray();
  }

  public static void jar(File file, File mapping) throws IOException {
    Protect p = new Protect();
    Path temp = Files.createTempFile(file.getParentFile().toPath(), "pack", ".tmp");
    try (ZipFile zip = new ZipFile(file);
        ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(temp))) {
      List<? extends ZipEntry> entries = Collections.list(zip.entries());
      for (var entry : entries)
        if (own(entry))
          try (var in = zip.getInputStream(entry)) {
            p.scan(in.readAllBytes());
          }
      for (var entry : entries) {
        String name = entry.getName();
        if (own(entry)) name = p.map(name.substring(0, name.length() - 6)) + ".class";
        ZipEntry next = new ZipEntry(name);
        next.setTimeLocal(java.time.LocalDateTime.of(2000, 1, 1, 0, 0));
        out.putNextEntry(next);
        try (var in = zip.getInputStream(entry)) {
          if (own(entry)) out.write(p.rewrite(in.readAllBytes()));
          else in.transferTo(out);
        }
        out.closeEntry();
      }
    }
    Files.write(
        mapping.toPath(),
        p.names.entrySet().stream().map(e -> e.getKey() + " " + e.getValue()).toList());
    Files.move(temp, file.toPath(), StandardCopyOption.REPLACE_EXISTING);
  }

  static boolean own(ZipEntry e) {
    return e.getName().startsWith("arch/") && e.getName().endsWith(".class");
  }

  public static void checks(File mapping, File root) throws IOException {
    Protect p = new Protect();
    for (var line : Files.readAllLines(mapping.toPath())) {
      var pair = line.split(" ");
      p.names.put(pair[0], pair[1]);
    }
    try (var files = Files.walk(root.toPath())) {
      for (Path f : files.filter(t -> t.toString().endsWith(".class")).toList())
        Files.write(f, p.rewrite(Files.readAllBytes(f)));
    }
  }
}
