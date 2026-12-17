import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Emits JVM instructions directly from typed TAC. The operand stack is empty at each IR boundary. */
public final class JvmGenerator {
    private static final String ARRAY = "ImmutableIntArray";
    private static final String ARRAY_TYPE = "L" + ARRAY + ";";
    private static final String INTEGER = "java/lang/Integer";
    private static final String OBJECT = "java/lang/Object";
    private static final String ASSERTION = "java/lang/AssertionError";
    private static final String INT_TUPLE = "[I";
    private static final String MIXED_TUPLE = "[Ljava/lang/Object;";
    private static final int SINGLE_RESULT = 1;
    private static final int MAX_PARAMETERS = 255;
    private static final int BYTE_LIMIT = 255;
    private static final int TUPLE_STORE_STACK = 4;
    private static final int OPCODE_SIZE = 1;
    private static final int SHORT_JUMP_SIZE = 3;
    private static final int WIDE_JUMP_SIZE = 5;

    private static final int ICONST_0 = 0x03;
    private static final int ICONST_1 = 0x04;
    private static final int LDC_W = 0x13;
    private static final int ILOAD = 0x15;
    private static final int ALOAD = 0x19;
    private static final int IALOAD = 0x2e;
    private static final int AALOAD = 0x32;
    private static final int ISTORE = 0x36;
    private static final int ASTORE = 0x3a;
    private static final int IASTORE = 0x4f;
    private static final int AASTORE = 0x53;
    private static final int POP = 0x57;
    private static final int DUP = 0x59;
    private static final int IADD = 0x60;
    private static final int ISUB = 0x64;
    private static final int IMUL = 0x68;
    private static final int IDIV = 0x6c;
    private static final int INEG = 0x74;
    private static final int IFEQ = 0x99;
    private static final int IF_ICMPEQ = 0x9f;
    private static final int IF_ICMPNE = 0xa0;
    private static final int IF_ICMPLT = 0xa1;
    private static final int IF_ICMPGE = 0xa2;
    private static final int IF_ICMPGT = 0xa3;
    private static final int IF_ICMPLE = 0xa4;
    private static final int GOTO = 0xa7;
    private static final int IRETURN = 0xac;
    private static final int ARETURN = 0xb0;
    private static final int INVOKEVIRTUAL = 0xb6;
    private static final int INVOKESPECIAL = 0xb7;
    private static final int INVOKESTATIC = 0xb8;
    private static final int NEW = 0xbb;
    private static final int NEWARRAY = 0xbc;
    private static final int ANEWARRAY = 0xbd;
    private static final int ATHROW = 0xbf;
    private static final int CHECKCAST = 0xc0;
    private static final int WIDE = 0xc4;
    private static final int GOTO_W = 0xc8;
    private static final int T_INT = 10;

    private final String owner;
    private final ClassFile file = new ClassFile();
    private final Map<String, String> descriptors = new HashMap<>();

    private JvmGenerator(String owner) {
        this.owner = owner;
    }

    public static byte[] generate(String name, Ir.Program program) throws IOException {
        if (!name.matches("[a-zA-Z_$][a-zA-Z0-9_$]*") || name.equals(ARRAY)) {
            throw new IllegalArgumentException("Invalid or reserved JVM class name: " + name);
        }

        JvmGenerator generator = new JvmGenerator(name);
        for (Ir.Function function : program.functions()) {
            generator.descriptors.put(function.getName(), descriptor(function));
        }

        for (Ir.Function function : program.functions()) {
            generator.new Method(function).emit();
        }

        return generator.file.finish(name);
    }

    private static String type(Ast.Type type) {
        if (type == Ast.Type.INT_ARRAY) {
            return ARRAY_TYPE;
        }

        return "I";
    }

    private static String descriptor(Ir.Function function) {
        if (function.getParameters().size() > MAX_PARAMETERS) {
            throw new IllegalArgumentException("Too many JVM parameters in " + function.getName());
        }

        StringBuilder descriptor = new StringBuilder("(");
        Map<String, Ast.Type> types = function.getTypes();
        for (String parameter : function.getParameters()) {
            descriptor.append(type(types.get(parameter)));
        }

        descriptor.append(')');
        List<Ir.Value> results = function.getCode().getLast().inputs();
        if (results.size() == SINGLE_RESULT) {
            return descriptor.append(type(types.get(results.getFirst().name()))).toString();
        }

        for (Ir.Value value : results) {
            if (types.get(value.name()) == Ast.Type.INT_ARRAY) {
                return descriptor.append(MIXED_TUPLE).toString();
            }
        }

        return descriptor.append(INT_TUPLE).toString();
    }

    private final class Method {
        private final Ir.Function function;
        private final String descriptor;
        private final Map<String, Integer> slots = new LinkedHashMap<>();
        private final Map<String, Integer> labels = new HashMap<>();
        private final Map<Integer, String> jumps = new HashMap<>();
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private final DataOutputStream code = new DataOutputStream(bytes);
        private int maxStack = TUPLE_STORE_STACK;

        Method(Ir.Function function) {
            this.function = function;
            descriptor = descriptors.get(function.getName());
            for (String name : function.getParameters()) {
                slots.put(name, slots.size());
            }

            for (Ir.Instruction instruction : function.getCode()) {
                for (String name : IrAnalysis.uses(instruction)) {
                    slots.putIfAbsent(name, slots.size());
                }

                for (String name : instruction.outputs()) {
                    slots.putIfAbsent(name, slots.size());
                }
            }
        }

        void emit() throws IOException {
            for (String name : slots.keySet()) {
                if (slots.get(name) >= function.getParameters().size() && !name.startsWith("%")) {
                    code.writeByte(ICONST_0);
                    if (array(name)) {
                        newIntArray();
                        invoke(INVOKESTATIC, ARRAY, "of", "([I)" + ARRAY_TYPE);
                    }

                    store(name);
                }
            }

            for (Ir.Instruction instruction : function.getCode()) {
                instruction(instruction);
            }

            byte[] binary = bytes.toByteArray();
            ByteBuffer buffer = ByteBuffer.wrap(binary);
            jumps.forEach((offset, label) -> buffer.putInt(offset + OPCODE_SIZE, labels.get(label) - offset));
            file.addMethod(function.getName(), descriptor, maxStack, slots.size(), binary);
        }

        private boolean array(String name) {
            return function.getTypes().get(name) == Ast.Type.INT_ARRAY;
        }

        private void indexed(int opcode, int operand) throws IOException {
            code.writeByte(opcode);
            code.writeShort(operand);
        }

        private void invoke(int opcode, String owner, String name, String signature) throws IOException {
            indexed(opcode, file.methodRef(owner, name, signature));
        }

        private void local(int opcode, String name) throws IOException {
            int slot = slots.get(name);
            if (slot > BYTE_LIMIT) {
                code.writeByte(WIDE);
                indexed(opcode, slot);
            } else {
                code.writeByte(opcode);
                code.writeByte(slot);
            }
        }

        private void load(Ir.Value value) throws IOException {
            if (value.constant() != null) {
                indexed(LDC_W, file.integer(value.constant()));
            } else if (array(value.name())) {
                local(ALOAD, value.name());
            } else {
                local(ILOAD, value.name());
            }
        }

        private void store(String name) throws IOException {
            if (array(name)) {
                local(ASTORE, name);
            } else {
                local(ISTORE, name);
            }
        }

        private void jump(String label) throws IOException {
            jumps.put(bytes.size(), label);
            code.writeByte(GOTO_W);
            code.writeInt(0);
        }

        private void instruction(Ir.Instruction instruction) throws IOException {
            if (instruction.op().equals("return")) {
                result(instruction.inputs());
                return;
            }

            for (Ir.Value input : instruction.inputs()) {
                load(input);
            }

            switch (instruction.op()) {
                case "label" -> labels.put(instruction.target(), bytes.size());
                case "jump" -> jump(instruction.target());
                case "branch" -> {
                    indexed(IFEQ, SHORT_JUMP_SIZE + WIDE_JUMP_SIZE);
                    jump(instruction.target());
                    jump(instruction.alternative());
                }
                case "fail" -> {
                    indexed(NEW, file.classRef(ASSERTION));
                    code.writeByte(DUP);
                    indexed(LDC_W, file.string(instruction.target()));
                    invoke(INVOKESPECIAL, ASSERTION, "<init>", "(Ljava/lang/Object;)V");
                    code.writeByte(ATHROW);
                }
                case "call" -> call(instruction);
                default -> {
                    operation(instruction.op());
                    store(instruction.outputs().getFirst());
                }
            }
        }

        private void operation(String op) throws IOException {
            switch (op) {
                case "mov", "copy" -> { }
                case "neg" -> code.writeByte(INEG);
                case "ADD" -> code.writeByte(IADD);
                case "SUB" -> code.writeByte(ISUB);
                case "MUL" -> code.writeByte(IMUL);
                case "DIV" -> code.writeByte(IDIV);
                case "load" -> invoke(INVOKEVIRTUAL, ARRAY, "get", "(I)I");
                case "with" -> invoke(INVOKEVIRTUAL, ARRAY, "with", "(II)" + ARRAY_TYPE);
                case "EQ" -> compare(IF_ICMPEQ);
                case "NEQ" -> compare(IF_ICMPNE);
                case "LT" -> compare(IF_ICMPLT);
                case "LE" -> compare(IF_ICMPLE);
                case "GT" -> compare(IF_ICMPGT);
                case "GE" -> compare(IF_ICMPGE);
                default -> throw new IllegalArgumentException("Unsupported IR operation: " + op);
            }
        }

        private void compare(int opcode) throws IOException {
            // Both paths leave one integer on the stack.
            indexed(opcode, SHORT_JUMP_SIZE + OPCODE_SIZE + SHORT_JUMP_SIZE);
            code.writeByte(ICONST_0);
            indexed(GOTO, SHORT_JUMP_SIZE + OPCODE_SIZE);
            code.writeByte(ICONST_1);
        }

        private void call(Ir.Instruction call) throws IOException {
            List<String> outputs = call.outputs();
            if (call.target().equals("length")) {
                invoke(INVOKEVIRTUAL, ARRAY, "length", "()I");
                store(outputs.getFirst());
                return;
            }

            maxStack = Math.max(maxStack, call.inputs().size());
            String signature = descriptors.get(call.target());
            invoke(INVOKESTATIC, owner, call.target(), signature);
            if (outputs.size() == SINGLE_RESULT) {
                store(outputs.getFirst());
                return;
            }

            for (int index = 0; index < outputs.size(); index++) {
                String output = outputs.get(index);
                code.writeByte(DUP);
                indexed(LDC_W, file.integer(index));
                if (signature.endsWith(INT_TUPLE)) {
                    code.writeByte(IALOAD);
                } else {
                    code.writeByte(AALOAD);
                    if (array(output)) {
                        indexed(CHECKCAST, file.classRef(ARRAY));
                    } else {
                        indexed(CHECKCAST, file.classRef(INTEGER));
                        invoke(INVOKEVIRTUAL, INTEGER, "intValue", "()I");
                    }
                }

                store(output);
            }

            code.writeByte(POP);
        }

        private void newIntArray() throws IOException {
            code.writeByte(NEWARRAY);
            code.writeByte(T_INT);
        }

        private void result(List<Ir.Value> results) throws IOException {
            if (results.size() == SINGLE_RESULT) {
                load(results.getFirst());
                if (descriptor.endsWith(ARRAY_TYPE)) {
                    code.writeByte(ARETURN);
                } else {
                    code.writeByte(IRETURN);
                }

                return;
            }

            boolean mixed = descriptor.endsWith(MIXED_TUPLE);
            indexed(LDC_W, file.integer(results.size()));
            if (mixed) {
                indexed(ANEWARRAY, file.classRef(OBJECT));
            } else {
                newIntArray();
            }

            for (int index = 0; index < results.size(); index++) {
                Ir.Value value = results.get(index);
                code.writeByte(DUP);
                indexed(LDC_W, file.integer(index));
                load(value);
                if (mixed) {
                    if (!array(value.name())) {
                        invoke(INVOKESTATIC, INTEGER, "valueOf", "(I)Ljava/lang/Integer;");
                    }

                    code.writeByte(AASTORE);
                } else {
                    code.writeByte(IASTORE);
                }
            }

            code.writeByte(ARETURN);
        }
    }
}
