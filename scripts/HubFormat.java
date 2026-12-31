import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.printer.DefaultPrettyPrinter;
import com.github.javaparser.printer.configuration.DefaultConfigurationOption;
import com.github.javaparser.printer.configuration.DefaultPrinterConfiguration;
import com.github.javaparser.printer.configuration.DefaultPrinterConfiguration.ConfigOption;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Reprints Java sources for the Plugin Hub token estimate: parsed and printed
 * again by JavaParser's default printer, with comments dropped.
 *
 * Usage: java -cp javaparser-core.jar HubFormat.java IN_DIR OUT_DIR FILE...
 * Each FILE is relative to IN_DIR and is written to the same path under OUT_DIR.
 */
public class HubFormat {
    public static void main(String[] args) throws Exception {
        Path in = Paths.get(args[0]);
        Path out = Paths.get(args[1]);
        JavaParser parser = new JavaParser(new ParserConfiguration()
            .setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_17)
            .setAttributeComments(false));
        DefaultPrinterConfiguration config = new DefaultPrinterConfiguration();
        config.removeOption(new DefaultConfigurationOption(ConfigOption.PRINT_COMMENTS));
        config.removeOption(new DefaultConfigurationOption(ConfigOption.PRINT_JAVADOC));
        DefaultPrettyPrinter printer = new DefaultPrettyPrinter(config);
        for (int i = 2; i < args.length; i++) {
            String source = new String(Files.readAllBytes(in.resolve(args[i])), StandardCharsets.UTF_8);
            ParseResult<CompilationUnit> result = parser.parse(source);
            if (!result.isSuccessful() || !result.getResult().isPresent()) {
                throw new IllegalStateException(args[i] + ": " + result.getProblems());
            }
            Path target = out.resolve(args[i]);
            Files.createDirectories(target.getParent());
            Files.write(target, printer.print(result.getResult().get()).getBytes(StandardCharsets.UTF_8));
        }
    }
}
