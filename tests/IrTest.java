import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

public final class IrTest {
    private static final int SAMPLE_LIMIT = 12;
    private static final int EXPECTED_FACTORIAL = 120;
    private static final int FACTORIAL_INPUT = 5;
    private static final int ARRAY_VALUE = 7;
    private static final int MODIFIED_VALUE = 8;
    private static final int RESULT_COUNT = 1;
    private static final int CONSTANT_RESULT = 14;

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    public static void main(String[] args) throws Exception {
        Ir.Program before;
        try (var reader = Files.newBufferedReader(Path.of("examples/hw4/program.funny"))) {
            Parser parser = new Parser(new TokenStream(new Lexer(reader)));
            Ast.Module module = parser.parseModule();
            check(parser.getDiagnostics().isEmpty(), "Parser diagnostics");
            before = new IrGenerator().generate(module);
        }
        Ir.Program after = new Ir.Program(before.functions().stream().map(new IrOptimizer()::optimize).toList(),
                before.formulas());

        for (int sample = 0; sample < SAMPLE_LIMIT; sample++) {
            for (String name : List.of("Compute", "Factorial", "Short")) {
                List<Object> input = List.of(sample);
                List<Object> expected = new IrInterpreter(before).run(name, input);
                check(expected.equals(new IrInterpreter(after).run(name, input)), "Execution changed: " + name);
            }
        }
        check(new IrInterpreter(after).run("Compute", List.of(0)).equals(List.of(CONSTANT_RESULT)),
                "Constant arithmetic result");

        check(new IrInterpreter(after).run("Factorial", List.of(FACTORIAL_INPUT)).equals(List.of(EXPECTED_FACTORIAL)),
                "Recursive calls");

        for (Ir.Program program : List.of(before, after)) {
            int[] input = {ARRAY_VALUE};
            List<Object> output = new IrInterpreter(program).run("Array", List.of(input));
            check(Arrays.equals((int[]) output.getFirst(), new int[]{MODIFIED_VALUE}), "Array update");
            check(input[0] == ARRAY_VALUE && output.getLast().equals(RESULT_COUNT), "Array copy and length");
            try {
                new IrInterpreter(program).run("Trap", List.of(0));
                throw new AssertionError("Dead division must still throw");
            } catch (ArithmeticException expected) {
                check(expected.getMessage() != null, "Division error");
            }
            for (Ir.Function function : program.functions()) {
                IrAnalysis.Flow flow = IrAnalysis.analyze(function);
                flow.conflicts().forEach((name, neighbors) -> {
                    for (String neighbor : neighbors) {
                        check(!flow.colors().get(name).equals(flow.colors().get(neighbor)), "Invalid coloring");
                    }
                });
                for (IrAnalysis.Block block : flow.blocks()) {
                    for (int successor : block.successors()) {
                        check(successor >= 0 && successor < flow.blocks().size(), "Invalid CFG edge");
                    }
                }
            }
        }
        int originalSize = before.functions().stream().mapToInt(function -> function.getCode().size()).sum();
        int optimizedSize = after.functions().stream().mapToInt(function -> function.getCode().size()).sum();
        check(optimizedSize < originalSize, "Optimization must remove instructions");
        System.out.println("HW4 checks passed; instructions " + originalSize + " -> " + optimizedSize);
    }
}
