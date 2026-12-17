import java.io.StringReader;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public final class ProjectTest {
    private static final int FIRST_ELEMENT = 6;
    private static final int NEW_ELEMENT = 7;
    private static final int LAST_ELEMENT = 2;
    private static final int LAST_INDEX = 1;
    private static final int UPDATE_INDEX = 1;
    private static final int WIDE_EXPRESSION_SIZE = 300;

    private static final String SOURCE = """
            positive(n:int) => n > 0;
            headIs(a:int[], x:int) => positive(length(a)) and a[0] == x;
            verify(x:int, a:int[]) returns r:int {
                assume positive(x);
                r = length(a);
                assert headIs(a, x);
            }

            change(a:int[]) returns b:int[] {
                old = a;
                b = old;
                b[0] = b[0] + 1;
                b[1] = old[0];
            }

            split(n:int) returns x:int, y:int, z:int { x=n; y=n+1; z=n+2; }
            combine(n:int) returns r:int {
                r, y, z = split(n);
                r = r * 100 + y * 10 + z;
            }

            mixed(a:int[]) returns b:int[], n:int { b = change(a); n = length(b); }
            unpack(a:int[]) returns r:int { b, n = mixed(a); r = b[0] + n; }
            sum(n:int) requires n >= 0 returns r:int ensures r >= 0 {
                i = 0;
                r = 0;
                while (i < n) invariant 0 <= i and i <= n {
                    j = 0;
                    while (j < i) { r = r + 1; j = j + 1; }
                    i = i + 1;
                }
            }

            fact(n:int) returns r:int {
                if (n <= 1) { r = 1; } else { r = n * fact(n - 1); }
            }

            short(x:int) returns r:int {
                if (x != 0 and 1/x > 0 or (x == 0 → 2 > x)) { r = 1; } else { r = 0; }
            }

            div(x:int) returns r:int { unused = 1 / x; r = 0; }
            read(a:int[]) returns r:int { unused = a[length(a)]; r = 0; }
            write(a:int[]) returns r:int { b = a; b[-1] = 0; r = 0; }
            add(x:int) returns r:int { r = x + 1; }
            never() returns r:int { if (false) { r = div(0); } else { r = 0; } }
            post() returns r:int ensures r != 0 { r = 0; }
            loop() returns r:int { r = 0; while (r < 1) invariant r == 0 { r = r + 1; } }
            """;

    private static void check(boolean ok, String message) {
        if (!ok) {
            throw new AssertionError(message);
        }
    }

    private static Ir.Program parse(String source, boolean checks) {
        return Main.parse(new StringReader(source), checks);
    }

    private static Class<?> compile(Ir.Program program) throws Exception {
        byte[] binary = JvmGenerator.generate("Sample", program);
        return new JvmRunner().load(binary);
    }

    private static void expect(Class<?> module, String function, String expected, String... args) throws Exception {
        String actual = JvmRunner.run(module, function, args);
        check(actual.equals(expected), function + " expected " + expected + ", got " + actual);
    }

    private static void trap(Class<?> module, Class<?> error, String function, String... args) throws Exception {
        try {
            JvmRunner.run(module, function, args);
        } catch (RuntimeException | AssertionError thrown) {
            check(error.isInstance(thrown), "Unexpected exception in " + function + ": " + thrown);
            if (thrown instanceof AssertionError) {
                check(thrown.getMessage().contains("failed at line"), "Missing contract location");
            }

            return;
        }

        throw new AssertionError("Expected " + error + " in " + function);
    }

    private static void frontend() throws Exception {
        Lexer lexer = new Lexer(new StringReader("b[0] = a[0]; // copy\ntrue → false"));
        List<String> tokens = new ArrayList<>();
        Lexer.Token token;
        do {
            token = lexer.yylex();
            tokens.add(token.type.name());
        } while (token.type != Lexer.TokenType.EOF);

        check(String.join(" ", tokens).equals("IDENT LBRACKET NUMBER RBRACKET ASSIGN IDENT LBRACKET NUMBER "
                + "RBRACKET SEMICOLON TRUE IMPLIES FALSE EOF"), "Token sequence");

        Ir.Program program = parse("f(a:int [ ]) returns r:int[] { b=a; b[0]=0; r=b; }", false);
        Ir.Function f = program.functions().getFirst();
        check(f.getTypes().get("b") == Ast.Type.INT_ARRAY, "Implicit array type");
        List<String> code = f.getCode().stream().map(Ir.Instruction::toString).toList();
        List<String> expected = List.of("b = copy [a]", "b = with [b, 0, 0]", "r = copy [b]", "return [r]");
        check(code.equals(expected), code.toString());

        Ast.Function ast = (Ast.Function) f.getCode().getLast().source();
        Ast.Block body = (Ast.Block) ast.getBody();
        Ast.Assign update = (Ast.Assign) body.getStatements().get(UPDATE_INDEX);
        check(update.getTarget().equals("b") && update.getIndices().getFirst() instanceof Ast.NumLit, "Update AST");

        reject("f() returns r:int { r=0 }", "SEMICOLON");
        reject("f() returns r:int { if (r > 0 { r=0; } }", "RPAREN");
        reject("f(a:int[]) returns r:int { a[0]=0; }", "read-only");
        reject("f(x:int) returns r:int { x=0; }", "read-only");
        reject("f() returns r:int { r=unknown; }", "Unknown variable");
        reject("f(a:int[]) returns r:int { b=0; b=a; }", "expected int");
        reject("f() returns r:int { a,b=f(); }", "Result count");
        reject("f() returns r:int { r=f(0); }", "Argument count");
        reject("f() returns r:int { assert r; }", "comparison operator");
    }

    private static void reject(String source, String reason) {
        reject(source, reason, false);
    }

    private static void reject(String source, String reason, boolean checks) {
        try {
            parse(source, checks);
        } catch (IllegalArgumentException error) {
            check(error.getMessage().contains(reason) && error.getMessage().contains("line "), error.getMessage());
            return;
        }

        throw new AssertionError("Accepted invalid source: " + source);
    }

    private static void abi(Class<?> module) throws Exception {
        int flags = module.getModifiers();
        check(Modifier.isPublic(flags) && Modifier.isFinal(flags), "Module modifiers");
        for (var method : module.getDeclaredMethods()) {
            int modifiers = method.getModifiers();
            check(Modifier.isPublic(modifiers) && Modifier.isStatic(modifiers), "Method modifiers");
        }

        check(module.getMethod("split", int.class).getReturnType() == int[].class, "Integer tuple ABI");
        check(module.getMethod("fact", int.class).getReturnType() == int.class, "Integer ABI");
        var change = module.getMethod("change", ImmutableIntArray.class);
        check(change.getReturnType() == ImmutableIntArray.class, "Array ABI");

        int[] source = {FIRST_ELEMENT, LAST_ELEMENT};
        ImmutableIntArray input = ImmutableIntArray.copyOf(source);
        source[0] = 0;
        ImmutableIntArray result = (ImmutableIntArray) change.invoke(null, input);
        check(input.get(0) == FIRST_ELEMENT && input.get(LAST_INDEX) == LAST_ELEMENT, "Input changed");
        check(result.get(0) == NEW_ELEMENT && result.get(LAST_INDEX) == FIRST_ELEMENT, "Functional update");
    }

    private static void execution(boolean checks) throws Exception {
        Ir.Program ir = parse(SOURCE, checks);
        for (Ir.Program version : List.of(ir, Main.optimize(ir))) {
            Class<?> module = compile(version);
            abi(module);
            expect(module, "split", "[3, 4, 5]", "3");
            expect(module, "combine", "345", "3");
            expect(module, "unpack", "9", "[6,2]");
            expect(module, "sum", "10", "5");
            expect(module, "fact", "720", "6");
            expect(module, "short", "1", "0");
            expect(module, "never", "0");
            expect(module, "add", "-2147483648", "2147483647");
            expect(module, "verify", "2", "6", "[6,2]");

            trap(module, ArithmeticException.class, "div", "0");
            trap(module, ArrayIndexOutOfBoundsException.class, "read", "[]");
            trap(module, ArrayIndexOutOfBoundsException.class, "write", "[1]");
            if (checks) {
                trap(module, AssertionError.class, "verify", "0", "[0]");
                trap(module, AssertionError.class, "verify", "1", "[]");
                trap(module, AssertionError.class, "sum", "-1");
                trap(module, AssertionError.class, "post");
                trap(module, AssertionError.class, "loop");
            } else {
                expect(module, "verify", "1", "0", "[0]");
                expect(module, "verify", "0", "1", "[]");
                expect(module, "sum", "0", "-1");
                expect(module, "post", "0");
                expect(module, "loop", "1");
            }
        }
    }

    private static void courseExamples(Path directory) throws Exception {
        List<Path> files;
        try (var paths = Files.walk(directory)) {
            files = paths.filter(path -> path.toString().endsWith(".funny")).sorted().toList();
        }

        int accepted = 0;
        int rejected = 0;
        for (Path file : files) {
            String name = file.getFileName().toString().replace(".funny", "");
            String source = Files.readString(file);
            String error = switch (name) {
                case "bad_missing_semicolon" -> "SEMICOLON";
                case "bad_missing_paren" -> "RPAREN";
                case "bad_unknown_identifier", "bad_ensures_unknown", "bad_invariant_undeclared" -> "Unknown variable";
                case "bad_arg_count", "bad_formula_arity", "bad_arg_mismatch_recursion" -> "Argument count";
                case "bad_unknown_function" -> "Unknown callable";
                case "bad_multi_in_expr", "bad_tuple_mismatch", "bad_minmax_tuple_use" -> "Multiple results";
                case "bad_int_condition", "bad_assert_nonpredicate" -> "comparison operator";
                case "bad_modify_param", "bad_modify_param_array", "good_while_nested" -> "read-only";
                case "bad_index_not_int" -> "Array index";
                case "bad_length_on_int" -> "Argument 1";
                default -> null;
            };

            if (error != null) {
                reject(source, error);
                rejected++;
                continue;
            }

            Ir.Program ir = parse(source, false);
            for (Ir.Program version : List.of(ir, Main.optimize(ir))) {
                Class<?> module = compile(version);
                switch (name) {
                    case "good_basic" -> expect(module, "main", "7");
                    case "good_parentheses" -> expect(module, "main", "-3");
                    case "good_precedence" -> expect(module, "main", "3");
                    case "good_unary", "good_multi_return" -> expect(module, "main", "1");
                    case "good_calls_single" -> expect(module, "main", "5");
                    case "good_nested_calls" -> expect(module, "main", "8");
                    case "good_chain_multi" -> expect(module, "main", "9");
                    case "good_if_basic" -> expect(module, "abs", "7", "-7");
                    case "good_nested_if" -> expect(module, "choose", "-8", "-3", "-8");
                    case "good_while_basic", "good_invariant_sum" -> expect(module, "sum", "10", "5");
                    case "good_array_head", "good_arrays_read_copy" -> expect(module, "head", "9", "[9,1]");
                    case "good_array_update_nested" -> expect(module, "setdiag", "[1, 3]", "[0,0]");
                    case "good_array_update_sugar" -> expect(module, "setfirst", "[42, 2]", "[1,2]");
                    case "good_length_bounds" -> expect(module, "getlast", "4", "[1,4]");
                    case "good_length_sum" -> expect(module, "sum2", "5", "[1,4]");
                    case "good_requires_ensures" -> expect(module, "incpos", "5", "4");
                    case "good_assert_assume" -> expect(module, "safe_div", "3", "9", "3");
                    case "good_formulas_sorted" -> expect(module, "check_sorted", "0", "[2,1]");
                    case "good_recursion_fact" -> expect(module, "fact", "120", "5");
                    case "good_minmax_normalize" -> expect(module, "normalize", "[-2, 8, 8]", "[3,-2,8]");
                    default -> throw new AssertionError("Missing expectation for " + file);
                }
            }

            accepted++;
        }

        System.out.println("Course examples: " + accepted + " executed, " + rejected + " rejected as expected");
    }

    public static void main(String[] args) throws Exception {
        frontend();
        execution(false);
        execution(true);

        String quantified = "f() returns r:int { r=0; assert forall(i:int | i==i); }";
        expect(compile(parse(quantified, false)), "f", "0");
        reject(quantified, "quantified predicate", true);
        reject("p() => p(); f() returns r:int { assert p(); }", "Recursive runtime formula", true);

        String wide = "f(x:int) returns y:int { y=x" + "+x".repeat(WIDE_EXPRESSION_SIZE) + "; }";
        expect(compile(parse(wide, false)), "f", "301", "1");

        String arrays = Files.readString(Path.of("examples/project/Arrays.funny"));
        Class<?> module = compile(Main.optimize(parse(arrays, true)));
        expect(module, "normalize", "[-2, 8, 1, 8]", "[3,8,1,-2]");
        expect(module, "minmax", "[-2, 8]", "[3,8,1,-2]");
        trap(module, AssertionError.class, "exactDivide", "7", "3");
        if (args.length > 0) {
            courseExamples(Path.of(args[0]));
        }

        System.out.println("Project checks passed");
    }
}
