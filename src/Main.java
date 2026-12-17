import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

public final class Main {
    private static final int FAILURE = 1;
    private static final int COLOR_COUNT_OFFSET = 1;
    private static final String USAGE = "Usage: Main <source.funny> [-d directory] [--class name] [-o report.txt] "
            + "[--no-opt] [--runtime-asserts] [--run function [args...]]";

    public static void main(String[] args) {
        try {
            if (args.length == 0) {
                throw new IllegalArgumentException(USAGE);
            }

            Path source = Path.of(args[0]);
            String stem = source.getFileName().toString().replaceFirst("\\.funny$", "");
            String name = stem.replaceAll("[^a-zA-Z0-9_$]", "_");
            if (name.isEmpty() || Character.isDigit(name.charAt(0)) || name.equals("ImmutableIntArray")) {
                name = "_" + name;
            }

            Path directory = Path.of("out", "funny");
            Path reportFile = null;
            String function = null;
            boolean optimize = true;
            boolean runtimeAsserts = false;

            int index = 1;
            while (index < args.length) {
                String option = args[index++];
                if (option.equals("--no-opt")) {
                    optimize = false;
                } else if (option.equals("--runtime-asserts")) {
                    runtimeAsserts = true;
                } else if (option.equals("--class") && index < args.length) {
                    name = args[index++];
                } else if (option.equals("-d") && index < args.length) {
                    directory = Path.of(args[index++]);
                } else if (option.equals("-o") && index < args.length) {
                    reportFile = Path.of(args[index++]);
                } else if (option.equals("--run") && index < args.length) {
                    function = args[index++];
                    break;
                } else {
                    throw new IllegalArgumentException("Unknown or incomplete option: " + option + "\n" + USAGE);
                }
            }

            Ir.Program before;
            try (Reader reader = Files.newBufferedReader(source)) {
                before = parse(reader, runtimeAsserts);
            }

            Ir.Program after = before;
            if (optimize) {
                after = optimize(before);
            }

            Path output = directory.resolve(name + ".class");
            if (reportFile != null) {
                Path reportPath = reportFile.toAbsolutePath().normalize();
                boolean overwritesSource = Files.exists(reportFile) && Files.isSameFile(source, reportFile);
                if (reportPath.equals(output.toAbsolutePath().normalize()) || overwritesSource) {
                    throw new IllegalArgumentException("The IR report must have a separate file");
                }
            }

            byte[] binary = JvmGenerator.generate(name, after);
            Class<?> compiled = new JvmRunner().load(binary);
            Files.createDirectories(directory);
            Files.write(output, binary);
            System.out.println("Wrote " + output);

            if (reportFile != null) {
                Files.createDirectories(reportFile.toAbsolutePath().getParent());
                Files.writeString(reportFile, report(before, after));
                System.out.println("Wrote " + reportFile);
            }

            if (function != null) {
                System.out.println(JvmRunner.run(compiled, function, Arrays.copyOfRange(args, index, args.length)));
            }
        } catch (Exception | LinkageError | AssertionError | StackOverflowError exception) {
            System.err.println("Funny error: " + exception);
            System.exit(FAILURE);
        }
    }

    static Ir.Program parse(Reader reader, boolean runtimeAsserts) {
        Parser parser = new Parser(new TokenStream(new Lexer(reader)));
        Ast.Module module = parser.parseModule();
        if (!parser.getDiagnostics().isEmpty()) {
            throw new IllegalArgumentException("Parse errors: " + parser.getDiagnostics());
        }

        return new IrGenerator(runtimeAsserts).generate(module);
    }

    static Ir.Program optimize(Ir.Program program) {
        var functions = program.functions().stream().map(new IrOptimizer()::optimize).toList();
        return new Ir.Program(functions, program.formulas());
    }

    public static String report(Ir.Program before, Ir.Program after) {
        StringBuilder text = new StringBuilder("IR BEFORE\n");
        append(text, before);
        text.append("\nIR AFTER\n");
        append(text, after);
        for (int index = 0; index < after.functions().size(); index++) {
            Ir.Function function = after.functions().get(index);
            IrAnalysis.Flow flow = IrAnalysis.analyze(function);
            int colors = 0;
            if (!flow.colors().isEmpty()) {
                colors = flow.colors().values().stream().mapToInt(Integer::intValue).max().orElseThrow()
                        + COLOR_COUNT_OFFSET;

            }
            text.append("\nFUNCTION ").append(function.getName()).append(" METRICS instructions ")
                    .append(before.functions().get(index).getCode().size()).append(" -> ")
                    .append(function.getCode().size()).append(", temporaries ")
                    .append(temporaries(before.functions().get(index))).append(" -> ").append(temporaries(function))
                    .append(", colors ").append(colors).append('\n');

            for (int block = 0; block < flow.blocks().size(); block++) {
                IrAnalysis.Block value = flow.blocks().get(block);
                text.append("B").append(block).append(" [").append(value.start()).append(", ")
                        .append(value.end()).append(") -> ").append(value.successors()).append('\n');

            }
            text.append("CONFLICTS AND COLORS\n");
            flow.conflicts().forEach((name, neighbors) -> text.append(name).append(" color=")
                    .append(flow.colors().get(name)).append(" neighbors=").append(neighbors).append('\n'));

        }
        return text.toString();
    }

    private static long temporaries(Ir.Function function) {
        return function.getCode().stream().flatMap(instruction -> instruction.outputs().stream())
                .filter(name -> name.startsWith("%")).distinct().count();
    }

    private static void append(StringBuilder text, Ir.Program program) {
        for (Ir.Formula formula : program.formulas()) {
            text.append("formula ").append(formula.name()).append(formula.parameters()).append('\n');
            text.append("  ").append(formula.body()).append('\n');
        }

        for (Ir.Function function : program.functions()) {
            text.append("function ").append(function.getName()).append(function.getParameters()).append('\n');
            text.append("types ").append(function.getTypes()).append('\n');
            text.append("specifications ").append(function.getSpecifications().size()).append('\n');
            for (Ir.Instruction instruction : function.getCode()) {
                text.append("  ").append(instruction).append('\n');
            }
        }
    }
}
