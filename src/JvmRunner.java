import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;

/** Each generated module gets a fresh namespace, including repeated compilations of the same name. */
final class JvmRunner extends ClassLoader {
    private static final int BRACKET_WIDTH = 1;

    Class<?> load(byte[] binary) {
        Class<?> module = defineClass(null, binary, 0, binary.length);
        module.getDeclaredMethods(); // Trigger verification before saving the module.
        return module;
    }

    static String run(Class<?> module, String function, String... inputs) throws ReflectiveOperationException {
        Method method = Arrays.stream(module.getDeclaredMethods()).filter(item -> item.getName().equals(function))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Unknown function: " + function));

        Class<?>[] types = method.getParameterTypes();
        if (inputs.length != types.length) {
            throw new IllegalArgumentException("Expected " + types.length + " arguments for " + function);
        }

        Object[] arguments = new Object[types.length];
        for (int index = 0; index < types.length; index++) {
            if (types[index] == int.class) {
                arguments[index] = Integer.parseInt(inputs[index]);
            } else {
                arguments[index] = parseArray(inputs[index]);
            }
        }

        try {
            Object value = method.invoke(null, arguments);
            if (value instanceof int[] tuple) {
                return Arrays.toString(tuple);
            }

            if (value instanceof Object[] tuple) {
                return Arrays.toString(tuple);
            }

            return value.toString();
        } catch (InvocationTargetException exception) {
            if (exception.getCause() instanceof RuntimeException cause) {
                throw cause;
            }

            if (exception.getCause() instanceof Error cause) {
                throw cause;
            }

            throw exception;
        }
    }

    private static ImmutableIntArray parseArray(String input) {
        if (!input.startsWith("[") || !input.endsWith("]")) {
            throw new IllegalArgumentException("Expected an array such as [1,2,3], got " + input);
        }

        String elements = input.substring(BRACKET_WIDTH, input.length() - BRACKET_WIDTH);
        if (elements.isBlank()) {
            return ImmutableIntArray.of();
        }

        String[] parts = elements.split(",", Integer.MAX_VALUE);
        return ImmutableIntArray.of(Arrays.stream(parts).map(String::trim).mapToInt(Integer::parseInt).toArray());
    }
}
