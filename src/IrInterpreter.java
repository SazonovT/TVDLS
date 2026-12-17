import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Reference executor for differential optimization tests; arithmetic is signed int32. */
public final class IrInterpreter {
    private static final int RIGHT = 1;
    private static final int STORED_VALUE = 2;
    private static final int STEP_LIMIT = 1000000;
    private static final int DEPTH_LIMIT = 100;
    private final Ir.Program program;
    private int steps;

    public IrInterpreter(Ir.Program program) {
        this.program = program;
    }

    public List<Object> run(String function, List<Object> arguments) {
        steps = 0;
        return execute(function, arguments, 0);
    }

    private List<Object> execute(String name, List<Object> arguments, int depth) {
        if (depth >= DEPTH_LIMIT) {
            throw new IllegalStateException("Call depth limit exceeded");
        }
        if (name.equals("length")) {
            return List.of(((int[]) arguments.getFirst()).length);
        }
        Ir.Function function = program.functions().stream().filter(item -> item.getName().equals(name))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Unknown function: " + name));

        if (arguments.size() != function.getParameters().size()) {
            throw new IllegalArgumentException("Argument count mismatch");
        }
        Map<String, Object> values = new HashMap<>();
        for (int index = 0; index < arguments.size(); index++) {
            values.put(function.getParameters().get(index), arguments.get(index));
        }

        for (var entry : function.getTypes().entrySet()) {
            String variable = entry.getKey();
            if (variable.startsWith("%") || values.containsKey(variable)) {
                continue;
            }

            if (entry.getValue() == Ast.Type.INT_ARRAY) {
                values.put(variable, new int[0]);
            } else {
                values.put(variable, 0);
            }
        }

        Map<String, Integer> labels = new HashMap<>();
        for (int index = 0; index < function.getCode().size(); index++) {
            Ir.Instruction instruction = function.getCode().get(index);
            if (instruction.op().equals("label")) {
                labels.put(instruction.target(), index);
            }
        }
        int pc = 0;
        while (pc < function.getCode().size()) {
            if (++steps > STEP_LIMIT) {
                throw new IllegalStateException("Instruction limit exceeded");
            }
            Ir.Instruction instruction = function.getCode().get(pc++);
            List<Object> inputs = instruction.inputs().stream().map(value -> value(value, values)).toList();
            switch (instruction.op()) {
                case "label": break;
                case "jump": pc = labels.get(instruction.target()); break;
                case "branch": {
                    if ((Integer) inputs.getFirst() != 0) {
                        pc = labels.get(instruction.target());
                    } else {
                        pc = labels.get(instruction.alternative());
                    }
                    break;
                }
                case "return": return new ArrayList<>(inputs);
                case "fail": throw new AssertionError(instruction.target());
                case "with": {
                    int[] copy = ((int[]) inputs.getFirst()).clone();
                    copy[(Integer) inputs.get(RIGHT)] = (Integer) inputs.get(STORED_VALUE);
                    values.put(instruction.outputs().getFirst(), copy);
                    break;
                }
                case "call": {
                    int nextDepth = depth;
                    nextDepth++;
                    List<Object> outputs = execute(instruction.target(), inputs, nextDepth);
                    for (int index = 0; index < outputs.size(); index++) {
                        values.put(instruction.outputs().get(index), outputs.get(index));
                    }
                    break;
                }
                default: {
                    Object result;
                    switch (instruction.op()) {
                        case "mov": result = inputs.getFirst(); break;
                        case "copy": result = ((int[]) inputs.getFirst()).clone(); break;
                        case "load": result = ((int[]) inputs.getFirst())[(Integer) inputs.get(RIGHT)]; break;
                        case "neg": result = -(Integer) inputs.getFirst(); break;
                        default: {
                            result = IrOptimizer.evaluate(instruction.op(), (Integer) inputs.getFirst(),
                                    (Integer) inputs.get(RIGHT));

                            break;
                        }
                    }
                    values.put(instruction.outputs().getFirst(), result);
                }
            }
        }
        throw new IllegalStateException("Missing return in " + name);
    }

    private Object value(Ir.Value value, Map<String, Object> values) {
        if (value.constant() != null) {
            return value.constant();
        }
        if (!values.containsKey(value.name())) {
            throw new IllegalStateException("Uninitialized value: " + value.name());
        }
        return values.get(value.name());
    }
}
