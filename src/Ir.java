import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Typed, non-SSA three-address code. Names starting with % are compiler temporaries. */
public final class Ir {
    private Ir() {}

    public record Value(String name, Integer constant) {
        public static Value name(String name) {
            return new Value(name, null);
        }

        public static Value constant(int value) {
            return new Value(null, value);
        }

        @Override
        public String toString() {
            if (constant != null) {
                return constant.toString();
            }
            return name;
        }
    }

    public record Instruction(String op, List<String> outputs, List<Value> inputs, String target,
            String alternative, Ast.Node source) {

        public Instruction {
            outputs = List.copyOf(outputs);
            inputs = List.copyOf(inputs);
        }

        public boolean terminator() {
            return op.equals("jump") || op.equals("branch") || op.equals("return") || op.equals("fail");
        }

        public boolean removable() {
            return List.of("mov", "ADD", "SUB", "MUL", "neg", "EQ", "NEQ", "LT", "LE", "GT", "GE")
                    .contains(op);
        }

        @Override
        public String toString() {
            String prefix = "";
            if (!outputs.isEmpty()) {
                prefix = String.join(", ", outputs) + " = ";
            }
            String suffix = "";
            if (target != null) {
                suffix = " " + target;
            }
            if (alternative != null) {
                suffix += ", " + alternative;
            }
            return prefix + op + " " + inputs + suffix;
        }
    }

    public static final class Function {
        private final String name;
        private final List<String> parameters;
        private final Map<String, Ast.Type> types;
        private final List<Instruction> code;
        private final List<Ast.PredNode> specifications;

        public Function(String name, List<String> parameters, Map<String, Ast.Type> types,
                List<Instruction> code, List<Ast.PredNode> specifications) {

            this.name = name;
            this.parameters = List.copyOf(parameters);
            this.types = new LinkedHashMap<>(types);
            this.code = new ArrayList<>(code);
            this.specifications = List.copyOf(specifications);
        }

        public String getName() { return name; }
        public List<String> getParameters() { return parameters; }
        public Map<String, Ast.Type> getTypes() { return types; }
        public List<Instruction> getCode() { return code; }
        public List<Ast.PredNode> getSpecifications() { return specifications; }

        public Function copy() {
            return new Function(name, parameters, types, code, specifications);
        }
    }

    public record Binding(String name, Ast.Type type) {
        @Override
        public String toString() {
            return name + ":" + type;
        }
    }

    /** Symbolic terms preserve lexical quantifier scopes without executing specifications. */
    public sealed interface Term permits Literal, Variable, Application, Quantified {
        Ast.Type type();
        Ast.Expr source();
    }

    public record Literal(long value, Ast.Type type, Ast.Expr source) implements Term {
        @Override
        public String toString() {
            if (type == Ast.Type.BOOL) {
                return Boolean.toString(value != 0);
            }

            return Long.toString(value);
        }
    }

    public record Variable(String name, Ast.Type type, Ast.Expr source) implements Term {
        @Override
        public String toString() {
            return name;
        }
    }

    public record Application(String op, String target, Ast.Type type, List<Term> inputs, Ast.Expr source)
            implements Term {

        public Application {
            inputs = List.copyOf(inputs);
        }

        @Override
        public String toString() {
            if (target != null) {
                return op + " " + target + inputs;
            }

            return op + inputs;
        }
    }

    public record Quantified(String kind, Binding variable, Term body, Ast.Expr source) implements Term {
        @Override
        public Ast.Type type() {
            return Ast.Type.BOOL;
        }

        @Override
        public String toString() {
            return kind + " (" + variable + " | " + body + ")";
        }
    }

    public record Formula(String name, List<Binding> parameters, Term body, Ast.Formula source) {
        public Formula {
            parameters = List.copyOf(parameters);
        }
    }

    public record Program(List<Function> functions, List<Formula> formulas) {
        public Program {
            functions = List.copyOf(functions);
            formulas = List.copyOf(formulas);
        }
    }
}
