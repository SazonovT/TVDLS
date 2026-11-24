import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class IrOptimizer {
    private static final int LEFT = 0;
    private static final int RIGHT = 1;
    private static final int IDENTITY = 1;
    private static final int TRUE = 1;

    public Ir.Function optimize(Ir.Function original) {
        Ir.Function result = original.copy();
        List<Ir.Instruction> folded = new ArrayList<>();
        for (IrAnalysis.Block block : IrAnalysis.analyze(result).blocks()) {
            Map<String, Integer> constants = new HashMap<>();
            for (int index = block.start(); index < block.end(); index++) {
                Ir.Instruction instruction = result.getCode().get(index);
                List<Ir.Value> inputs = instruction.inputs().stream().map(value -> {
                    if (value.name() != null && constants.containsKey(value.name())) {
                        return Ir.Value.constant(constants.get(value.name()));
                    }
                    return value;
                }).toList();
                Ir.Instruction replacement = new Ir.Instruction(instruction.op(), instruction.outputs(), inputs,
                        instruction.target(), instruction.alternative(), instruction.source());

                replacement = simplify(replacement);
                for (String output : replacement.outputs()) {
                    constants.remove(output);
                }
                if (replacement.op().equals("mov") && replacement.inputs().getFirst().constant() != null) {
                    constants.put(replacement.outputs().getFirst(), replacement.inputs().getFirst().constant());
                }
                folded.add(replacement);
            }
        }
        result.getCode().clear();
        result.getCode().addAll(folded);
        boolean changed = true;
        while (changed) {
            changed = false;
            IrAnalysis.Flow flow = IrAnalysis.analyze(result);
            List<Ir.Instruction> kept = new ArrayList<>();
            for (int index = 0; index < result.getCode().size(); index++) {
                Ir.Instruction instruction = result.getCode().get(index);
                boolean dead = instruction.removable() && !instruction.outputs().isEmpty()
                        && instruction.outputs().stream().noneMatch(flow.liveOut().get(index)::contains);

                if (dead) {
                    changed = true;
                } else {
                    kept.add(instruction);
                }
            }
            result.getCode().clear();
            result.getCode().addAll(kept);
        }
        return result;
    }

    private Ir.Instruction simplify(Ir.Instruction instruction) {
        List<Ir.Value> inputs = instruction.inputs();
        if (instruction.op().equals("neg") && inputs.getFirst().constant() != null) {
            return move(instruction, Ir.Value.constant(-inputs.getFirst().constant()));
        }
        if (inputs.size() > RIGHT && instruction.removable()) {
            Ir.Value left = inputs.get(LEFT);
            Ir.Value right = inputs.get(RIGHT);
            if (left.constant() != null && right.constant() != null) {
                int value = evaluate(instruction.op(), left.constant(), right.constant());
                return move(instruction, Ir.Value.constant(value));
            }
            if ((instruction.op().equals("ADD") || instruction.op().equals("SUB"))
                    && Integer.valueOf(0).equals(right.constant())) {

                return move(instruction, left);
            }
            if (instruction.op().equals("MUL") && Integer.valueOf(IDENTITY).equals(right.constant())) {
                return move(instruction, left);
            }
            if (instruction.op().equals("MUL") && Integer.valueOf(0).equals(right.constant())) {
                return move(instruction, Ir.Value.constant(0));
            }
        }
        return instruction;
    }

    private Ir.Instruction move(Ir.Instruction instruction, Ir.Value value) {
        return new Ir.Instruction("mov", instruction.outputs(), List.of(value), null, null, instruction.source());
    }

    public static int evaluate(String op, int left, int right) {
        switch (op) {
            case "ADD": return left + right;
            case "SUB": return left - right;
            case "MUL": return left * right;
            case "DIV": return left / right;
            default: break;
        }
        boolean result;
        switch (op) {
            case "EQ": result = left == right; break;
            case "NEQ": result = left != right; break;
            case "LT": result = left < right; break;
            case "LE": result = left <= right; break;
            case "GT": result = left > right; break;
            case "GE": result = left >= right; break;
            default: throw new IllegalArgumentException("Unknown operation: " + op);
        }
        if (result) {
            return TRUE;
        }
        return 0;
    }
}
