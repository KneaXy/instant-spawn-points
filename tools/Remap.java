import java.io.*; import java.nio.file.*; import java.util.*; import java.util.jar.*;
import org.objectweb.asm.*; import org.objectweb.asm.commons.*;
/** Renames Minecraft 1.12.2 classes to SRG names, for compiling only. Args: Forge jar (holds the names), output folder, jars. The output is never redistributed. */
public class Remap {
    static final Map<String, String> classes = new HashMap<>(), fields = new HashMap<>(), methods = new HashMap<>();
    static final Map<String, List<String>> parents = new HashMap<>();
    static String find(Map<String, String> map, String owner, String key) {
        String found = map.get(owner + "/" + key);
        if (found != null) return found;
        for (String parent : parents.getOrDefault(owner, Collections.emptyList())) if ((found = find(map, parent, key)) != null) return found;
        return null;
    }
    public static void main(String[] args) throws Exception {
        List<String> table = new ArrayList<>();
        try (JarFile forge = new JarFile(args[0]); BufferedReader in = new BufferedReader(new InputStreamReader(
                new LZMA.LzmaInputStream(forge.getInputStream(forge.getEntry("deobfuscation_data-1.12.2.lzma"))), "UTF-8"))) {
            for (String line; (line = in.readLine()) != null;) table.add(line);
        }
        for (String line : table) {
            String[] p = line.split(" ");
            if (p[0].equals("CL:")) classes.put(p[1], p[2]);
            if (p[0].equals("FD:")) fields.put(p[1], p[2].substring(p[2].lastIndexOf('/') + 1));
            if (p[0].equals("MD:")) methods.put(p[1] + p[2], p[3].substring(p[3].lastIndexOf('/') + 1));
        }
        for (int i = 2; i < args.length; i++) try (JarFile jar = new JarFile(args[i])) {
            for (JarEntry e : Collections.list(jar.entries())) if (e.getName().endsWith(".class")) {
                ClassReader r = new ClassReader(jar.getInputStream(e)); List<String> up = new ArrayList<>(Arrays.asList(r.getInterfaces()));
                if (r.getSuperName() != null) up.add(0, r.getSuperName()); parents.put(r.getClassName(), up);
            }
        }
        Remapper names = new Remapper() {
            public String map(String n) { return classes.getOrDefault(n, n); }
            public String mapFieldName(String o, String n, String d) { String f = find(fields, o, n); return f == null ? n : f; }
            public String mapMethodName(String o, String n, String d) { String f = find(methods, o, n + d); return f == null ? n : f; }
        };
        for (int i = 2; i < args.length; i++) {
            Path out = Paths.get(args[1], Paths.get(args[i]).getFileName().toString().replace(".jar", "-srg.jar")); int count = 0;
            try (JarFile jar = new JarFile(args[i]); JarOutputStream o = new JarOutputStream(Files.newOutputStream(out))) {
                for (JarEntry e : Collections.list(jar.entries())) if (e.getName().endsWith(".class")) {
                    ClassReader r = new ClassReader(jar.getInputStream(e)); ClassWriter w = new ClassWriter(0); r.accept(new RemappingClassAdapter(w, names), ClassReader.EXPAND_FRAMES);
                    o.putNextEntry(new JarEntry(names.map(r.getClassName()) + ".class")); o.write(w.toByteArray()); count++;
                }
            }
            System.out.println(out.getFileName() + " : " + count + " classes");
        }
    }
}