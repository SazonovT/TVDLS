import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

public final class CheckExamples {
    private static final int UNIT = 1;
    private static final int DIVISION_SAMPLE_LIMIT = 12;

    public static void main(String[] args) throws Exception {
        IrInterpreter interpreter;
        try (var reader = Files.newBufferedReader(Path.of("hw6/procedures.funny"))) {
            Parser parser = new Parser(new TokenStream(new Lexer(reader)));
            Ast.Module module = parser.parseModule();
            if (!parser.getDiagnostics().isEmpty()) {
                throw new IllegalStateException("Funny parse errors: " + parser.getDiagnostics());
            }

            interpreter = new IrInterpreter(new IrGenerator().generate(module));
        }

        int[] values = {Integer.MIN_VALUE, -UNIT, 0, UNIT, Integer.MAX_VALUE};
        for (int lo : values) {
            for (int hi : values) {
                if (lo <= hi) {
                    for (int x : values) {
                        check(interpreter, "clamp", List.of(x, lo, hi), List.of(Math.clamp(x, lo, hi)));
                    }
                }
            }
        }

        for (int n = 0; n <= DIVISION_SAMPLE_LIMIT; n++) {
            for (int d = UNIT; d <= DIVISION_SAMPLE_LIMIT; d++) {
                check(interpreter, "divide", List.of(n, d), List.of(n / d, n % d));
            }
        }
        check(interpreter, "divide", List.of(Integer.MAX_VALUE, Integer.MAX_VALUE), List.of(UNIT, 0));
        check(interpreter, "divide", List.of(Integer.MAX_VALUE, Integer.MAX_VALUE - UNIT), List.of(UNIT, UNIT));

        int[][] arrays = {{}, {0}, {-UNIT}, {0, UNIT}, {0, Integer.MIN_VALUE, -UNIT}, {Integer.MAX_VALUE, 0, -UNIT}};
        for (int[] array : arrays) {
            int first = IntStream.range(0, array.length).filter(i -> array[i] < 0).findFirst().orElse(array.length);
            check(interpreter, "firstNegative", List.of(array), List.of(first));
        }

        System.out.println("HW6 examples passed: clamp, divide, firstNegative.");
    }

    private static void check(IrInterpreter interpreter, String function, List<Object> inputs, List<Object> expected) {
        List<Object> actual = interpreter.run(function, inputs);
        if (!actual.equals(expected)) {
            String call = function + Arrays.deepToString(inputs.toArray());
            throw new AssertionError(call + " returned " + actual + ", expected " + expected);
        }
    }
}
