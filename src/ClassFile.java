import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/** Minimal class file writer for static methods with a single Code attribute. */
final class ClassFile {
    private static final int MAGIC = 0xCAFEBABE;
    private static final int JAVA_5 = 49;
    private static final int PUBLIC_FINAL_SUPER = 0x0031;
    private static final int PUBLIC_STATIC = 0x0009;
    private static final int CODE_HEADER_AND_TABLE_COUNTS = 12;
    private static final int ONE_ATTRIBUTE = 1;
    private static final int FIRST_POOL_INDEX = 1;
    private static final int UTF8 = 1;
    private static final int INTEGER = 3;
    private static final int CLASS = 7;
    private static final int STRING = 8;
    private static final int METHOD_REF = 10;
    private static final int NAME_AND_TYPE = 12;

    private record Entry(int tag, int first, int second, String text) {}

    private final Map<Entry, Integer> indices = new HashMap<>();
    private final ByteArrayOutputStream pool = new ByteArrayOutputStream();
    private final DataOutputStream constants = new DataOutputStream(pool);
    private final ByteArrayOutputStream methods = new ByteArrayOutputStream();
    private final DataOutputStream body = new DataOutputStream(methods);
    private int methodCount;

    private int entry(Entry entry) throws IOException {
        Integer existing = indices.get(entry);
        if (existing != null) {
            return existing;
        }

        int index = indices.size() + FIRST_POOL_INDEX;
        if (index >= Character.MAX_VALUE) {
            throw new IllegalArgumentException("JVM constant pool limit exceeded");
        }

        indices.put(entry, index);
        constants.writeByte(entry.tag());
        switch (entry.tag()) {
            case UTF8 -> constants.writeUTF(entry.text());
            case INTEGER -> constants.writeInt(entry.first());
            case CLASS, STRING -> constants.writeShort(entry.first());
            case METHOD_REF, NAME_AND_TYPE -> {
                constants.writeShort(entry.first());
                constants.writeShort(entry.second());
            }
            default -> throw new IllegalArgumentException("Unsupported constant pool tag");
        }

        return index;
    }

    private int utf8(String value) throws IOException {
        return entry(new Entry(UTF8, 0, 0, value));
    }

    int integer(int value) throws IOException {
        return entry(new Entry(INTEGER, value, 0, null));
    }

    int string(String value) throws IOException {
        return entry(new Entry(STRING, utf8(value), 0, null));
    }

    int classRef(String name) throws IOException {
        return entry(new Entry(CLASS, utf8(name), 0, null));
    }

    int methodRef(String owner, String name, String descriptor) throws IOException {
        int signature = entry(new Entry(NAME_AND_TYPE, utf8(name), utf8(descriptor), null));
        return entry(new Entry(METHOD_REF, classRef(owner), signature, null));
    }

    void addMethod(String name, String descriptor, int stack, int locals, byte[] code) throws IOException {
        if (methodCount >= Character.MAX_VALUE || locals > Character.MAX_VALUE || code.length > Character.MAX_VALUE) {
            throw new IllegalArgumentException("JVM class or method size limit exceeded at " + name);
        }

        methodCount++;
        body.writeShort(PUBLIC_STATIC);
        body.writeShort(utf8(name));
        body.writeShort(utf8(descriptor));
        body.writeShort(ONE_ATTRIBUTE);
        body.writeShort(utf8("Code"));
        body.writeInt(CODE_HEADER_AND_TABLE_COUNTS + code.length);
        body.writeShort(stack);
        body.writeShort(locals);
        body.writeInt(code.length);
        body.write(code);
        body.writeShort(0); // exception handlers
        body.writeShort(0); // nested attributes
    }

    byte[] finish(String name) throws IOException {
        int self = classRef(name);
        int parent = classRef("java/lang/Object");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream file = new DataOutputStream(bytes);
        file.writeInt(MAGIC);
        file.writeShort(0);
        file.writeShort(JAVA_5);
        file.writeShort(indices.size() + FIRST_POOL_INDEX);
        pool.writeTo(file);

        file.writeShort(PUBLIC_FINAL_SUPER);
        file.writeShort(self);
        file.writeShort(parent);
        file.writeShort(0); // interfaces
        file.writeShort(0); // fields
        file.writeShort(methodCount);
        methods.writeTo(file);
        file.writeShort(0); // class attributes
        return bytes.toByteArray();
    }
}
