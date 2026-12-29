import java.io.BufferedReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.tinyremapper.OutputConsumerPath;
import net.fabricmc.tinyremapper.TinyRemapper;
import net.fabricmc.tinyremapper.TinyUtils;
import net.fabricmc.tinyremapper.extension.mixin.MixinExtension;

/**
 * The mod is written with Mojang's official names. The game uses other names: "intermediary" on Fabric, SRG on Forge.
 *
 * mappings: official.txt intermediary.tiny srg.txt outputDirectory
 * jar: mappings from to input output [classpath...]
 */
public class Remap {
    public static void main(String[] args) throws Exception {
        if (args[0].equals("mappings")) mappings(args);
        else jar(args);
    }

    static void jar(String[] args) throws Exception {
        TinyRemapper remapper = TinyRemapper.newRemapper()
            .withMappings(TinyUtils.createTinyMappingProvider(Path.of(args[1]), args[2], args[3]))
            .extension(new MixinExtension())
            .ignoreConflicts(true)
            .build();
        try (OutputConsumerPath output = new OutputConsumerPath.Builder(Path.of(args[5])).build()) {
            for (int i = 6; i < args.length; i++) remapper.readClassPath(Path.of(args[i]));
            remapper.readInputs(Path.of(args[4]));
            remapper.apply(output);
        } finally {
            remapper.finish();
        }
    }

    record Member(String owner, String desc, String name, String official) {}

    static void mappings(String[] args) throws Exception {
        Map<String, String> toOfficial = new HashMap<>(); // named class -> official class
        List<String> lines = Files.readAllLines(Path.of(args[1]));
        for (String line : lines) {
            if (line.startsWith("#") || line.startsWith(" ")) continue;
            String[] names = line.substring(0, line.length() - 1).split(" -> ");
            toOfficial.put(slashes(names[0]), slashes(names[1]));
        }
        // Names of the game file, by official class + name + descriptor. SRG fields have no descriptor.
        Map<String, String> intermediary = new HashMap<>();
        try (BufferedReader reader = Files.newBufferedReader(Path.of(args[2]))) {
            for (String line; (line = reader.readLine()) != null;) {
                String[] p = line.split("\t");
                if (p[0].equals("CLASS")) intermediary.put(p[1], p[2]);
                else if (p.length > 4) intermediary.put(p[1] + " " + p[3] + " " + p[2], p[4]);
            }
        }
        Map<String, String> srg = new HashMap<>();
        String owner = null;
        for (String line : Files.readAllLines(Path.of(args[3]))) {
            if (line.startsWith("tsrg2") || line.startsWith("\t\t")) continue;
            String[] p = line.trim().split(" ");
            if (!line.startsWith("\t")) owner = p[0];
            else if (p[1].startsWith("(")) srg.put(owner + " " + p[0] + " " + p[1], p[2]);
            else srg.put(owner + " " + p[0], p[1]);
        }

        StringBuilder named = new StringBuilder("v1\tofficial\tnamed\n");
        StringBuilder fabric = new StringBuilder("v1\tnamed\tintermediary\n");
        StringBuilder forge = new StringBuilder("v1\tnamed\tsrg\n");
        String type = null;
        for (String line : lines) {
            if (line.startsWith("#")) continue;
            if (!line.startsWith(" ")) {
                type = slashes(line.split(" -> ")[0]);
                String official = toOfficial.get(type);
                named.append("CLASS\t" + official + "\t" + type + "\n");
                fabric.append("CLASS\t" + type + "\t" + intermediary.getOrDefault(official, official) + "\n");
                forge.append("CLASS\t" + type + "\t" + type + "\n");
                continue;
            }
            Member member = member(type, line.trim());
            String officialOwner = toOfficial.get(type);
            String officialDesc = official(member.desc, toOfficial);
            boolean method = member.desc.startsWith("(");
            if (member.name.startsWith("<")) continue;
            String kind = method ? "METHOD\t" : "FIELD\t";
            named.append(kind + officialOwner + "\t" + officialDesc + "\t" + member.official + "\t" + member.name + "\n");
            String key = officialOwner + " " + member.official;
            String target = intermediary.get(key + " " + officialDesc);
            if (target != null) fabric.append(kind + type + "\t" + member.desc + "\t" + member.name + "\t" + target + "\n");
            target = srg.get(method ? key + " " + officialDesc : key);
            if (target != null) forge.append(kind + type + "\t" + member.desc + "\t" + member.name + "\t" + target + "\n");
        }
        Path directory = Path.of(args[4]);
        Files.writeString(directory.resolve("named.tiny"), named);
        Files.writeString(directory.resolve("fabric.tiny"), fabric);
        Files.writeString(directory.resolve("forge.tiny"), forge);
    }

    /** "12:15:int add(int,java.lang.String) -> a" or "int count -> b" */
    static Member member(String owner, String line) {
        String[] sides = line.split(" -> ");
        String left = sides[0].substring(sides[0].lastIndexOf(':') + 1);
        int space = left.indexOf(' ');
        String type = descriptor(left.substring(0, space));
        String name = left.substring(space + 1);
        int bracket = name.indexOf('(');
        if (bracket < 0) return new Member(owner, type, name, sides[1]);
        StringBuilder desc = new StringBuilder("(");
        String parameters = name.substring(bracket + 1, name.length() - 1);
        if (!parameters.isEmpty()) for (String parameter : parameters.split(",")) desc.append(descriptor(parameter));
        return new Member(owner, desc.append(')').append(type).toString(), name.substring(0, bracket), sides[1]);
    }

    static String descriptor(String type) {
        if (type.endsWith("[]")) return "[" + descriptor(type.substring(0, type.length() - 2));
        return switch (type) {
            case "void" -> "V";
            case "boolean" -> "Z";
            case "byte" -> "B";
            case "char" -> "C";
            case "short" -> "S";
            case "int" -> "I";
            case "long" -> "J";
            case "float" -> "F";
            case "double" -> "D";
            default -> "L" + slashes(type) + ";";
        };
    }

    static String official(String desc, Map<String, String> classes) {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < desc.length(); i++) {
            char c = desc.charAt(i);
            result.append(c);
            if (c != 'L') continue;
            int end = desc.indexOf(';', i);
            String name = desc.substring(i + 1, end);
            result.append(classes.getOrDefault(name, name)).append(';');
            i = end;
        }
        return result.toString();
    }

    static String slashes(String name) {
        return name.replace('.', '/');
    }
}
