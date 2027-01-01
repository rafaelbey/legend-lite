import org.eclipse.collections.impl.factory.Lists;
import org.finos.legend.pure.m3.navigation.Instance;
import org.finos.legend.pure.m3.navigation.M3Properties;
import org.finos.legend.pure.m3.navigation.ProcessorSupport;
import org.finos.legend.pure.m3.serialization.runtime.PureRuntime;
import org.finos.legend.pure.m4.coreinstance.CoreInstance;
import org.finos.legend.pure.runtime.java.interpreted.FunctionExecutionInterpreted;
import org.finos.legend.pure.runtime.java.interpreted.testHelper.PureTestBuilderInterpreted;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Asks legend-pure itself: each function {@code ask::q_<name>(): String[*]} of a file is run by legend-pure's own
 * interpreter, with legend-engine's core and functions on the class path, and its values are printed (README.md). It
 * settles what the right answer is where lite and legend-engine differ, or where legend-engine's looks wrong.
 *
 * <pre>
 * bazel run //tools/reference:pure_ask -- FILE.pure...
 * </pre>
 *
 * A file is compiled, asked and taken out again before the next; one that does not compile is named and passed over.
 */
public final class PureAsk {

    private static final Pattern QUESTION = Pattern.compile("function ask::(q_\\w+)\\(\\)");

    private PureAsk() {
    }

    public static void main(String[] args) throws Exception {
        FunctionExecutionInterpreted interpreter = PureTestBuilderInterpreted.getFunctionExecutionInterpreted();
        for (String file : args) {
            Path path = typed(file);
            String text = Files.readString(path);
            String source = "ask_" + path.getFileName().toString().replaceAll("[^A-Za-z0-9.]", "_");
            PureRuntime runtime = interpreter.getPureRuntime();
            try {
                runtime.createInMemorySource(source, text);
                runtime.compile();
                for (Matcher m = QUESTION.matcher(text); m.find(); ) {
                    System.out.println(m.group(1) + " = " + answer(interpreter, m.group(1)));
                }
            } catch (RuntimeException e) {
                System.out.println("does not compile: " + file + ": " + reason(e));
            }
            runtime.delete(source);
            runtime.compile();
        }
        // the interpreter's own threads would keep the process alive
        System.exit(0);
    }

    /** The question's values, or {@code !!} and why it has none. */
    private static String answer(FunctionExecutionInterpreted interpreter, String question) {
        CoreInstance function = interpreter.getPureRuntime().getFunction("ask::" + question + "():String[*]");
        if (function == null) {
            return "!! not a function ask::" + question + "(): String[*]";
        }
        try {
            CoreInstance result = interpreter.start(function, Lists.immutable.<CoreInstance>empty());
            ProcessorSupport support = interpreter.getPureRuntime().getProcessorSupport();
            List<String> values = new ArrayList<>();
            for (CoreInstance value : Instance.getValueForMetaPropertyToManyResolved(result, M3Properties.values, support)) {
                values.add(value.getName());
            }
            return values.toString();
        } catch (RuntimeException | StackOverflowError e) {
            return "!! " + reason(e);
        }
    }

    private static String reason(Throwable e) {
        Throwable cause = e;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        return (cause.getMessage() == null ? cause.toString() : cause.getMessage()).replace('\n', ' ');
    }

    /** A path as typed: under {@code bazel run}, relative to the caller's directory. */
    private static Path typed(String path) {
        String caller = System.getenv("BUILD_WORKING_DIRECTORY");
        return caller == null ? Path.of(path) : Path.of(caller).resolve(path);
    }
}
