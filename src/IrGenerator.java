import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class IrGenerator {
    private static final int SINGLE_INDEX = 1;
    private static final int BOOLEAN_TRUE = 1;
    private static final int DISPLAY_OFFSET = 1;
    private final boolean runtimeAsserts;
    private final Map<String, Ast.Formula> definitions = new LinkedHashMap<>();
    private final Set<String> expanding = new HashSet<>();
    private Map<String, Ir.Value> bindings = Map.of();
    private final List<Ir.Instruction> code = new ArrayList<>();
    private final Map<String, Ast.Type> types = new LinkedHashMap<>();
    private final List<Ast.PredNode> specifications = new ArrayList<>();
    private int temporary;
    private int label;

    public IrGenerator() {
        this(false);
    }

    public IrGenerator(boolean runtimeAsserts) {
        this.runtimeAsserts = runtimeAsserts;
    }

    public Ir.Program generate(Ast.Module module) {
        List<SemanticAnalyzer.Diagnostic> errors = new SemanticAnalyzer().analyze(module);
        if (!errors.isEmpty()) {
            throw new IllegalArgumentException("Invalid program: " + errors);
        }
        definitions.clear();
        for (Ast.Node item : module.getItems()) {
            if (item instanceof Ast.Formula formula) {
                definitions.put(formula.getName(), formula);
            }
        }

        List<Ir.Function> functions = new ArrayList<>();
        List<Ir.Formula> formulas = new ArrayList<>();
        for (Ast.Node item : module.getItems()) {
            if (item instanceof Ast.Function function) {
                functions.add(function(function));
            } else if (item instanceof Ast.Formula formula) {
                formulas.add(new Ir.Formula(formula.getName(), formula.getParams().stream()
                        .map(parameter -> new Ir.Binding(parameter.getName(), parameter.getType())).toList(),
                        term(formula.getBody()), formula));

            }
        }
        return new Ir.Program(functions, formulas);
    }

    private Ir.Term term(Ast.Expr expression) {
        if (expression instanceof Ast.NumLit number) {
            return new Ir.Literal(number.getValue(), Ast.Type.INT, number);
        }

        if (expression instanceof Ast.BoolLit literal) {
            int value = 0;
            if (literal.getValue()) {
                value = BOOLEAN_TRUE;
            }

            return new Ir.Literal(value, Ast.Type.BOOL, literal);
        }

        if (expression instanceof Ast.Var variable) {
            return new Ir.Variable(variable.getName(), variable.getInferredType(), variable);
        }

        if (expression instanceof Ast.Neg negation) {
            return application("neg", null, List.of(term(negation.getOperand())), expression);
        }

        if (expression instanceof Ast.Arith arithmetic) {
            return application(arithmetic.getOp().name(), null,
                    List.of(term(arithmetic.getLeft()), term(arithmetic.getRight())), expression);

        }

        if (expression instanceof Ast.ArrayAccess access) {
            List<Ir.Term> inputs = new ArrayList<>();
            inputs.add(new Ir.Variable(access.getArray(), Ast.Type.INT_ARRAY, access));
            inputs.addAll(access.getIndices().stream().map(this::term).toList());
            return application("load", null, inputs, expression);
        }

        if (expression instanceof Ast.Call call) {
            return application("call", call.getName(), call.getArgs().stream().map(this::term).toList(), expression);
        }

        if (expression instanceof Ast.FormulaRef reference) {
            return application("formula", reference.getName(),
                    reference.getArgs().stream().map(this::term).toList(), expression);

        }

        if (expression instanceof Ast.Comparison comparison) {
            return application(comparison.getOp().name(), null,
                    List.of(term(comparison.getLeft()), term(comparison.getRight())), expression);

        }

        if (expression instanceof Ast.Not negation) {
            return application("not", null, List.of(term(negation.getOperand())), expression);
        }

        if (expression instanceof Ast.AndOr logical) {
            return application(logical.getOp().name(), null,
                    List.of(term(logical.getLeft()), term(logical.getRight())), expression);

        }

        if (expression instanceof Ast.Implies implication) {
            return application("implies", null,
                    List.of(term(implication.getLeft()), term(implication.getRight())), expression);

        }

        if (expression instanceof Ast.Quantifier quantifier) {
            Ast.VariableDef variable = quantifier.getVariable();
            Ir.Binding binding = new Ir.Binding(variable.getName(), variable.getType());
            return new Ir.Quantified(quantifier.getKind().name(), binding, term(quantifier.getBody()), quantifier);

        }

        throw new IllegalArgumentException("Unsupported formula expression " + expression.getClass());
    }

    private Ir.Term application(String op, String target, List<Ir.Term> inputs, Ast.Expr source) {
        return new Ir.Application(op, target, source.getInferredType(), inputs, source);
    }

    private Ir.Function function(Ast.Function function) {
        code.clear();
        types.clear();
        specifications.clear();
        temporary = 0;
        label = 0;
        List<Ast.VariableDef> declarations = new ArrayList<>(function.getParams());
        declarations.addAll(function.getReturns());
        declarations.addAll(function.getLocals());
        for (Ast.VariableDef declaration : declarations) {
            types.put(declaration.getName(), declaration.getType());
        }
        specification("requires", function.getRequires());
        statement(function.getBody());
        specification("ensures", function.getEnsures());

        List<Ir.Value> results = function.getReturns().stream()
                .map(definition -> Ir.Value.name(definition.getName())).toList();

        emit("return", List.of(), results, null, null, function);
        return new Ir.Function(function.getName(), function.getParams().stream()
                .map(Ast.VariableDef::getName).toList(), types, code, specifications);
    }

    private void emit(String op, List<String> outputs, List<Ir.Value> inputs, String target,
            String alternative, Ast.Node source) {

        code.add(new Ir.Instruction(op, outputs, inputs, target, alternative, source));
    }

    private Ir.Value temp(Ast.Type type) {
        String name = "%t" + temporary++;
        types.put(name, type);
        return Ir.Value.name(name);
    }

    private String label() { return "L" + label++; }

    private void mark(String name, Ast.Node source) {
        emit("label", List.of(), List.of(), name, null, source);
    }

    private void jump(String name, Ast.Node source) {
        emit("jump", List.of(), List.of(), name, null, source);
    }

    private Ir.Value operation(String op, List<Ir.Value> inputs, Ast.Expr expression) {
        Ir.Value result = temp(expression.getInferredType());
        emit(op, List.of(result.name()), inputs, null, null, expression);
        return result;
    }

    private Ir.Value expression(Ast.IntExpr expression) {
        if (expression instanceof Ast.NumLit number) {
            return Ir.Value.constant((int) number.getValue());
        }
        if (expression instanceof Ast.Var variable) {
            return bindings.getOrDefault(variable.getName(), Ir.Value.name(variable.getName()));
        }
        if (expression instanceof Ast.Neg negation) {
            return operation("neg", List.of(expression(negation.getOperand())), expression);
        }
        if (expression instanceof Ast.Arith arithmetic) {
            Ir.Value left = expression(arithmetic.getLeft());
            Ir.Value right = expression(arithmetic.getRight());
            return operation(arithmetic.getOp().name(), List.of(left, right), expression);
        }
        if (expression instanceof Ast.ArrayAccess access) {
            if (access.getIndices().size() != SINGLE_INDEX) {
                throw new IllegalArgumentException("Only one-dimensional arrays are supported");
            }
            Ir.Value array = bindings.getOrDefault(access.getArray(), Ir.Value.name(access.getArray()));
            return operation("load", List.of(array, expression(access.getIndices().getFirst())), expression);
        }
        if (expression instanceof Ast.Call call) {
            return call(call).getFirst();
        }
        throw new IllegalArgumentException("Unsupported expression " + expression.getClass());
    }

    private List<Ir.Value> call(Ast.Call call) {
        List<Ir.Value> inputs = new ArrayList<>();
        for (Ast.IntExpr argument : call.getArgs()) {
            inputs.add(expression(argument));
        }
        List<Ast.Type> results = List.of(call.getInferredType());
        if (call.getInferredType().getKind() == Ast.Type.Kind.TUPLE) {
            results = call.getInferredType().getElements();
        }
        List<Ir.Value> outputs = results.stream().map(this::temp).toList();
        emit("call", outputs.stream().map(Ir.Value::name).toList(), inputs, call.getName(), null, call);
        return outputs;
    }

    private void move(String name, Ir.Value value, Ast.Node source) {
        String op = "mov";
        if (types.get(name) == Ast.Type.INT_ARRAY) {
            op = "copy";
        }
        emit(op, List.of(name), List.of(value), null, null, source);
    }

    private String location(Ast.Node node) {
        return "line " + (node.getLine() + DISPLAY_OFFSET) + ", col " + (node.getColumn() + DISPLAY_OFFSET);
    }

    private void specification(String kind, Ast.PredNode predicate) {
        if (predicate == null) {
            return;
        }

        specifications.add(predicate);
        if (runtimeAsserts) {
            String success = label();
            String failure = label();
            condition(predicate, success, failure);
            mark(failure, predicate);
            emit("fail", List.of(), List.of(), kind + " failed at " + location(predicate), null, predicate);
            mark(success, predicate);
        }
    }

    private void inline(Ast.FormulaRef reference, String yes, String no) {
        String name = reference.getName();
        if (!expanding.add(name)) {
            throw new IllegalArgumentException("Recursive runtime formula '" + name + "' at " + location(reference));
        }

        Ast.Formula formula = definitions.get(name);
        Map<String, Ir.Value> outer = bindings;
        try {
            Map<String, Ir.Value> arguments = new LinkedHashMap<>();
            for (int index = 0; index < reference.getArgs().size(); index++) {
                String parameter = formula.getParams().get(index).getName();
                arguments.put(parameter, expression(reference.getArgs().get(index)));
            }

            bindings = arguments;
            condition(formula.getBody(), yes, no);
        } finally {
            bindings = outer;
            expanding.remove(name);
        }
    }

    private void statement(Ast.Statement statement) {
        if (statement instanceof Ast.Block block) {
            for (Ast.Statement child : block.getStatements()) {
                statement(child);
            }
        } else if (statement instanceof Ast.Assign assignment) {
            if (assignment.getIndices().isEmpty()) {
                move(assignment.getTarget(), expression(assignment.getValue()), assignment);
            } else {
                Ir.Value index = expression(assignment.getIndices().getFirst());
                Ir.Value value = expression(assignment.getValue());
                String array = assignment.getTarget();
                emit("with", List.of(array), List.of(Ir.Value.name(array), index, value), null, null, assignment);
            }
        } else if (statement instanceof Ast.TupleAssign assignment) {
            List<Ir.Value> results = call(assignment.getCall());
            for (int index = 0; index < results.size(); index++) {
                move(assignment.getTargets().get(index), results.get(index), assignment);
            }
        } else if (statement instanceof Ast.If conditional) {
            String yes = label();
            String no = label();
            String end = label();
            condition(conditional.getCond(), yes, no);
            mark(yes, conditional);
            statement(conditional.getThenBranch());
            jump(end, conditional);
            mark(no, conditional);
            statement(conditional.getElseBranch());
            mark(end, conditional);
        } else if (statement instanceof Ast.While loop) {
            String check = label();
            String body = label();
            String end = label();
            mark(check, loop);
            specification("invariant", loop.getInvariant());
            condition(loop.getCond(), body, end);
            mark(body, loop);
            statement(loop.getBody());
            jump(check, loop);
            mark(end, loop);
        } else if (statement instanceof Ast.Assert assertion) {
            specification("assert", assertion.getPredicate());
        } else if (statement instanceof Ast.Assume assumption) {
            specification("assume", assumption.getPredicate());
        } else if (statement != null) {
            throw new IllegalArgumentException("Unsupported statement " + statement.getClass());
        }
    }

    private void condition(Ast.PredNode condition, String yes, String no) {
        if (condition instanceof Ast.BoolLit literal) {
            if (literal.getValue()) {
                jump(yes, literal);
            } else {
                jump(no, literal);
            }
        } else if (condition instanceof Ast.Comparison comparison) {
            Ir.Value left = expression(comparison.getLeft());
            Ir.Value right = expression(comparison.getRight());
            Ir.Value result = operation(comparison.getOp().name(), List.of(left, right), comparison);
            emit("branch", List.of(), List.of(result), yes, no, comparison);
        } else if (condition instanceof Ast.Not not) {
            condition(not.getOperand(), no, yes);
        } else if (condition instanceof Ast.AndOr logical) {
            String next = label();
            if (logical.getOp() == Ast.AndOr.Op.AND) {
                condition(logical.getLeft(), next, no);
            } else {
                condition(logical.getLeft(), yes, next);
            }
            mark(next, logical);
            condition(logical.getRight(), yes, no);
        } else if (condition instanceof Ast.Implies implication) {
            String next = label();
            condition(implication.getLeft(), next, yes);
            mark(next, implication);
            condition(implication.getRight(), yes, no);
        } else if (condition instanceof Ast.FormulaRef reference) {
            inline(reference, yes, no);
        } else {
            throw new IllegalArgumentException("Cannot execute a quantified predicate at " + location(condition));
        }
    }
}
