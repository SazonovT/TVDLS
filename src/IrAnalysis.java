import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

public final class IrAnalysis {
    private static final int NEXT = 1;

    public record Block(int start, int end, List<Integer> successors) {}
    public record Flow(List<Block> blocks, List<Set<String>> liveIn, List<Set<String>> liveOut,
            Map<String, Set<String>> conflicts, Map<String, Integer> colors) {}

    private IrAnalysis() {}

    public static Set<String> uses(Ir.Instruction instruction) {
        Set<String> result = new LinkedHashSet<>();
        for (Ir.Value input : instruction.inputs()) {
            if (input.name() != null) {
                result.add(input.name());
            }
        }
        return result;
    }

    public static Flow analyze(Ir.Function function) {
        List<Ir.Instruction> code = function.getCode();
        Map<String, Integer> labels = new HashMap<>();
        TreeSet<Integer> leaders = new TreeSet<>();
        leaders.add(0);
        for (int index = 0; index < code.size(); index++) {
            Ir.Instruction instruction = code.get(index);
            if (instruction.op().equals("label")) {
                labels.put(instruction.target(), index);
                leaders.add(index);
            }
            if (instruction.terminator() && index + NEXT < code.size()) {
                leaders.add(index + NEXT);
            }
        }
        List<List<Integer>> successors = new ArrayList<>();
        List<Set<String>> in = new ArrayList<>();
        List<Set<String>> out = new ArrayList<>();
        for (int index = 0; index < code.size(); index++) {
            Ir.Instruction instruction = code.get(index);
            List<Integer> next = new ArrayList<>();
            if (instruction.op().equals("jump") || instruction.op().equals("branch")) {
                next.add(labels.get(instruction.target()));
                if (instruction.alternative() != null) {
                    next.add(labels.get(instruction.alternative()));
                }
            } else if (!instruction.op().equals("return") && index + NEXT < code.size()) {
                next.add(index + NEXT);
            }
            successors.add(next);
            in.add(new LinkedHashSet<>());
            out.add(new LinkedHashSet<>());
        }
        boolean changed = true;
        while (changed) {
            changed = false;
            for (int index = code.size() - 1; index >= 0; index--) {
                Set<String> nextOut = new LinkedHashSet<>();
                for (int successor : successors.get(index)) {
                    nextOut.addAll(in.get(successor));
                }
                Set<String> nextIn = new LinkedHashSet<>(nextOut);
                nextIn.removeAll(code.get(index).outputs());
                nextIn.addAll(uses(code.get(index)));
                if (!nextIn.equals(in.get(index)) || !nextOut.equals(out.get(index))) {
                    changed = true;
                    in.set(index, nextIn);
                    out.set(index, nextOut);
                }
            }
        }
        List<Integer> starts = new ArrayList<>(leaders);
        List<Block> blocks = new ArrayList<>();
        Map<Integer, Integer> owners = new HashMap<>();
        for (int block = 0; block < starts.size(); block++) {
            int end = code.size();
            if (block + NEXT < starts.size()) {
                end = starts.get(block + NEXT);
            }
            for (int index = starts.get(block); index < end; index++) {
                owners.put(index, block);
            }
            blocks.add(new Block(starts.get(block), end, new ArrayList<>()));
        }
        for (Block block : blocks) {
            if (block.end() > block.start()) {
                for (int successor : successors.get(block.end() - NEXT)) {
                    block.successors().add(owners.get(successor));
                }
            }
        }
        Map<String, Set<String>> graph = new LinkedHashMap<>();
        for (Ir.Instruction instruction : code) {
            for (String name : instruction.outputs()) {
                graph.putIfAbsent(name, new TreeSet<>());
            }
            for (String name : uses(instruction)) {
                graph.putIfAbsent(name, new TreeSet<>());
            }
        }
        for (int index = 0; index < code.size(); index++) {
            connect(graph, in.get(index));
            Set<String> simultaneous = new LinkedHashSet<>(out.get(index));
            simultaneous.addAll(code.get(index).outputs());
            connect(graph, simultaneous);
        }
        List<String> order = new ArrayList<>(graph.keySet());
        order.sort(Comparator.<String>comparingInt(name -> graph.get(name).size()).reversed()
                .thenComparing(Comparator.naturalOrder()));

        Map<String, Integer> colors = new LinkedHashMap<>();
        for (String name : order) {
            Set<Integer> used = new HashSet<>();
            for (String neighbor : graph.get(name)) {
                if (colors.containsKey(neighbor)) {
                    used.add(colors.get(neighbor));
                }
            }
            int color = 0;
            while (used.contains(color)) {
                color++;
            }
            colors.put(name, color);
        }
        return new Flow(blocks, in, out, graph, colors);
    }

    private static void connect(Map<String, Set<String>> graph, Set<String> live) {
        for (String left : live) {
            for (String right : live) {
                if (!left.equals(right)) {
                    graph.get(left).add(right);
                }
            }
        }
    }
}
