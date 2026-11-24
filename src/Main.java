import java.nio.file.Files;
import java.nio.file.Path;

public final class Main {
    private static final int FAILURE = 1;
    private static final int COLOR_COUNT_OFFSET = 1;
    private static final String DEFAULT_OUTPUT = "report.txt";

    public static void main(String[] args) {
        try {
            if (args.length == 0) {
                throw new IllegalArgumentException("Usage: Main <source.funny> [--no-opt] [-o report.txt]");
            }

            boolean optimize = true;
            Path output = Path.of(DEFAULT_OUTPUT);
            int index = 0;
            index++;
            while (index < args.length) {
                String option = args[index++];
                if (option.equals("--no-opt")) {
                    optimize = false;
                } else if (option.equals("-o") && index < args.length) {
                    output = Path.of(args[index++]);
                } else {
                    throw new IllegalArgumentException("Unknown or incomplete option: " + option);
                }
            }

            Ast.Module module;
            try (var reader = Files.newBufferedReader(Path.of(args[0]))) {
                Parser parser = new Parser(new TokenStream(new Lexer(reader)));
                module = parser.parseModule();
                if (!parser.getDiagnostics().isEmpty()) {
                    throw new IllegalArgumentException("Parse errors: " + parser.getDiagnostics());
                }
            }

            Ir.Program before = new IrGenerator().generate(module);
            Ir.Program after = before;
            if (optimize) {
                after = new Ir.Program(before.functions().stream().map(new IrOptimizer()::optimize).toList(),
                        before.formulas());

            }

            String report = report(before, after);
            Files.writeString(output, report);
            System.out.println("Wrote " + output);
        } catch (Exception exception) {
            System.err.println("HW4 error: " + exception.getMessage());
            System.exit(FAILURE);
        }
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
