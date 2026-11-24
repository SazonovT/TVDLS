import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class IrFormulaTest {
    private static final int EXPECTED_FORMULAS = 4;
    private static final int EXPECTED_FUNCTIONS = 1;

    private static void check(boolean condition, String message) {
        if (condition == false) {
            throw new AssertionError(message);
        }
    }

    private static Ast.Module parse(String source) {
        Parser parser = new Parser(new TokenStream(new Lexer(new StringReader(source))));
        Ast.Module module = parser.parseModule();
        check(parser.getDiagnostics().isEmpty(), "Unexpected parse errors: " + parser.getDiagnostics());
        return module;
    }

    private static void inspect(Ir.Term term, Set<String> operations) {
        check(term.source() != null, "Every term must retain its source");
        if (term instanceof Ir.Variable && term.source() instanceof Ast.ArrayAccess) {
            check(term.type() == Ast.Type.INT_ARRAY, "Array load base must retain its array type");
        } else {
            check(term.type() == term.source().getInferredType(), "Term types must match semantic annotations");
        }

        if (term instanceof Ir.Application application) {
            operations.add(application.op());
            for (Ir.Term input : application.inputs()) {
                inspect(input, operations);
            }
        } else if (term instanceof Ir.Quantified quantified) {
            operations.add(quantified.kind());
            check(quantified.variable().type() == Ast.Type.INT, "Quantified variable type");
            inspect(quantified.body(), operations);
        }
    }

    public static void main(String[] args) throws Exception {
        String source = """
                forward(a:int[]) => nested(a, length(a));
                nested(a:int[], n:int) =>
                    forall(i:int | i >= 0 -> exists(j:int | j < n and a[i] != a[j]));
                logic(x:int, y:int) =>
                    not false and (true or x == y) and x > y and x <= y;
                arithmetic(x:int, y:int) => -(x + y) - x * y / y >= 0;
                run(x:int) returns r:int { r = x; }
                """;

        Ast.Module module = parse(source);
        IrGenerator generator = new IrGenerator();
        Ir.Program program = generator.generate(module);
        check(program.formulas().size() == EXPECTED_FORMULAS, "All formulas must be lowered");
        check(program.functions().size() == EXPECTED_FUNCTIONS, "Formulas must remain separate from executable code");
        Ir.Formula forward = program.formulas().getFirst();
        check(forward.source() == module.getItems().getFirst(), "Formula source must be preserved");
        check(forward.parameters().equals(List.of(new Ir.Binding("a", Ast.Type.INT_ARRAY))), "Typed parameters");
        Ir.Application reference = (Ir.Application) forward.body();
        check(reference.op().equals("formula") && reference.target().equals("nested"), "Forward formula reference");
        check(reference.inputs().getFirst() instanceof Ir.Variable, "Array argument must remain a variable");
        Ir.Application length = (Ir.Application) reference.inputs().getLast();
        check(length.op().equals("call") && length.target().equals("length"), "Function and formula calls differ");

        Set<String> operations = new HashSet<>();
        for (Ir.Formula formula : program.formulas()) {
            inspect(formula.body(), operations);
        }

        check(operations.containsAll(List.of("FORALL", "EXISTS", "implies", "AND", "OR", "not", "load", "call",
                "formula", "ADD", "SUB", "MUL", "DIV", "neg", "EQ", "NEQ", "LT", "LE", "GT", "GE")),
                "Every supported expression must be lowered");

        Ir.Formula nested = program.formulas().stream().filter(formula -> formula.name().equals("nested"))
                .findFirst().orElseThrow();

        check(nested.body().toString().equals("FORALL (i:int | implies[GE[i, 0], "
                + "EXISTS (j:int | AND[LT[j, n], NEQ[load[a, i], load[a, j]]])])"),
                "Nested quantifiers must retain their scopes and operand order");

        Ir.Program optimized = new Ir.Program(program.functions().stream().map(new IrOptimizer()::optimize).toList(),
                program.formulas());

        check(optimized.formulas().equals(program.formulas()), "Optimization must preserve symbolic formulas");
        String report = Main.report(program, optimized);
        check(report.contains("formula forward[a:int[]]\n  formula nested[a, call length[a]]"), "Formula report");
        check(generator.generate(parse("empty() => true;")).functions().isEmpty(), "Formula-only module");
        check(program.formulas().size() == EXPECTED_FORMULAS, "Generator reuse must preserve earlier programs");

        try {
            generator.generate(parse("invalid(x:int) => missing(x);"));
            throw new AssertionError("Invalid formula must be rejected");
        } catch (IllegalArgumentException expected) {
            check(expected.getMessage().startsWith("Invalid program:"), "Semantic validation before lowering");
        }

        Ir.Program example = generator.generate(parse(Files.readString(Path.of("examples/hw4/formulas.funny"))));
        check(example.formulas().isEmpty() == false, "Formula example");
        System.out.println("Formula IR checks passed");
    }
}
