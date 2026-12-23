import javax.tools.ToolProvider;
import java.nio.file.*;
import java.util.*;

/** Small dependency-free build runner (works with JDK 21 source-file launching). */
class Build {
    public static void main(String[] args) throws Exception {
        var compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) throw new IllegalStateException("JDK 21 is required (not just a JRE)");
        Files.createDirectories(Path.of("build/classes"));
        List<String> options = new ArrayList<>(List.of("-source", "21", "-target", "21", "-d", "build/classes"));
        for (String dir : List.of("src", "tests")) {
            try (var files = Files.walk(Path.of(dir))) {
                files.filter(p -> p.toString().endsWith(".java")).sorted()
                    .forEach(p -> options.add(p.toString()));
            }
        }
        int result = compiler.run(null, System.out, System.err, options.toArray(String[]::new));
        if (result != 0) System.exit(result);
        System.out.println("Compiled " + (options.size() - 6) + " source files.");
    }
}
