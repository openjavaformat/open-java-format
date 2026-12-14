# ADR-006: The column limit on the last dot of a method chain

## Status
Accepted

## Date
2026-12-14

## Context

A method chain that fits in 120 columns is broken when more than 80 characters come before its last `.` (#340). In an assignment the chain moves below the `=`; after `return` and in an argument it breaks one call per line:

```java
        int javaFiles =
                (int) parameters.files().stream().filter(Main::isJavaFile).count();

        return parametersWithAVeryLongNamexxxx.files().stream()
                .filter(Main::isJavaFile)
                .count();
```

On one line these are 91 and 97 columns.

**Where it comes from.** palantir-java-format added the rule in 2019 for builders ([issue 69](https://github.com/palantir/palantir-java-format/issues/69), [pull request 70](https://github.com/palantir/palantir-java-format/pull/70)): a `new Response.Builder().request(request)...build()` of 120 columns read worse on one line than one call per line. [Pull request 71](https://github.com/palantir/palantir-java-format/pull/71) extended it the same day to chains that start with a constructor or a parenthesized expression, as that builder does: the level that `visitDot` opens. Later it covered partially inlined levels ([101](https://github.com/palantir/palantir-java-format/pull/101)) and nested chains, and was narrowed to the dots before method calls ([123](https://github.com/palantir/palantir-java-format/pull/123)). In the code:

- `JavaInputAstVisitor.METHOD_CHAIN_COLUMN_LIMIT = 80` is the `columnLimitBeforeLastBreak` of the levels that `visitDot`, `visitRegularDot` and `visitDotWithPrefix` open, and the break before a method call in a chain has `hasColumnLimit` (`shouldHaveColumnLimit`).
- `Level.tryToFitOnOneLine` rejects one line when more than 80 characters would come before such a break. The check recurses, so every level around the chain, an assignment, an argument list, a `+`, fails to fit on one line as well.
- The same mechanism, with 60, keeps the annotations of a record parameter apart (`ANNOTATION_RECORD_PARAMETER_COLUMN_LIMIT`). That use is not in question here.

The site documents the rule as part of the style: [Style, "Call chains"](https://openjavaformat.dev/style/#call-chains), with the layout below the `=` as its second example. google-java-format has no such limit: a chain stays on one line when the line fits.

**What it does in practice.** In the measurements below, the places it changes are mostly short chains inside a longer statement, not builders:

```diff
-                Logger.log(
-                        JFR_SYSTEM,
-                        ERROR,
-                        "Error in Periodic task: " + t.getClass().getName());
+                Logger.log(JFR_SYSTEM, ERROR, "Error in Periodic task: " + t.getClass().getName());
```

```diff
-        assertThat(StringWrapper.wrap(100, input, insideLine, Formatter.create()))
-                .isEqualTo(output);
+        assertThat(StringWrapper.wrap(100, input, insideLine, Formatter.create())).isEqualTo(output);
```

```diff
-        Formatter formatter = Formatter.createFormatter(
-                JavaFormatterOptions.builder().style(Style.OJF).build());
+        Formatter formatter = Formatter.createFormatter(JavaFormatterOptions.builder().style(Style.OJF).build());
```

Of the 1,225 places that dropping the limit changes in the JDK, 441 had the chain itself broken before a dot; in the other 784 the chain stayed whole and the statement around it broke instead: below the `=`, one argument per line, at a `+`.

## Measurements

Each variant was built from 5667261c with the limit made configurable, and run on:

- **JDK 21**: 9,340 files of `java.base`, `java.desktop`, `java.xml`, `jdk.compiler`, `java.net.http`, `java.sql`, `jdk.httpserver`, `jdk.jfr` and `jdk.jshell`, the set #335 was checked on. They were formatted with 5667261c first, so the numbers are what each variant does to code that 21.1.x formatted. The reference is that output formatted once more by 5667261c: 21 files change on a second run for reasons of their own (strings, comments) and are left out.
- **This repository**: its 213 Java files under `src/main/java` and `src/test/java`, the same way.
- **The test cases**: the expected output of the 940 case files of `test-cases-java17` and `test-cases-java21`; the cases of `testdata` come three times, in LF, CRLF and CR, and are counted once.

| Variant | JDK files | JDK places | JDK lines | Own files (of 213) | Test cases | #340's examples |
|---|---:|---:|---:|---:|---:|---|
| A. Keep 80 | 0 | 0 | 0 | 0 | 0 | broken |
| B. No limit | 630 | 1,225 | −1,875 | 104 | 26 | fixed |
| C. 90 | 467 | 823 | −1,115 | 87 | 16 | fixed; the same at 99 columns |
| C. 100 | 591 | 1,123 | −1,621 | 100 | 21 | fixed |
| C. 110 | 629 | 1,225 | −1,869 | 104 | 25 | fixed |
| D. Only chains of 3 calls or more | 507 | 875 | −1,112 | 75 | 15 | broken: they have 4 calls |
| D. Only chains of 5 calls or more | 615 | 1,195 | −1,745 | 104 | 23 | fixed |
| E. From the start of the chain, a rough prototype | 626 | 1,215 | −1,840 | 103 | 26 | fixed |

A place is a run of changed lines. No variant makes a file longer.

For scale: #335 changed 8 of the same JDK files. Since 21.0.0 joining and wrapping strings reformatted 1,023 of the 15,620 files of a larger JDK set ([Migrate](https://openjavaformat.dev/migrate/)), 6.5%; dropping this limit is 6.7%.

What a limit of 80 does that no limit would not. First the example of [issue 69](https://github.com/palantir/palantir-java-format/issues/69), which made palantir-java-format add the rule, as the variant without the limit lays it out; it is not from the measured sets. Then two of the measured changes in the JDK:

```diff
-        return new Response.Builder()
-                .request(request)
-                .protocol(Protocol.HTTP_1_1)
-                .code(code)
-                .message("unused")
-                .build();
+        return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("unused").build();
```

```diff
-        List<String> throwsList = executableElement.getThrownTypes().stream()
-                .map(TypeMirror::toString)
-                .toList();
+        List<String> throwsList =
+                executableElement.getThrownTypes().stream().map(TypeMirror::toString).toList();
```

```diff
-        return (JCIdent) new JCIdent((sym.name != names.empty) ? sym.name : sym.flatName(), sym)
-                .setPos(pos)
-                .setType(sym.type);
+        return (JCIdent)
+                new JCIdent((sym.name != names.empty) ? sym.name : sym.flatName(), sym).setPos(pos).setType(sym.type);
```

Only 5 JDK files have a chain of six calls or more that the limit breaks, all of them `StringBuilder.append` runs and `BigInteger` arithmetic.

## Decision

**A: the limit stays at 80**, as palantir-java-format has it (`JavaInputAstVisitor.METHOD_CHAIN_COLUMN_LIMIT`). The layouts of #340 are the style's, not a bug, and #340 is closed as not planned.

- The rule is a documented part of the style: the site's Style page describes it under ["Call chains"](https://openjavaformat.dev/style/#call-chains), with the layout below the `=` as one of its examples, and open-java-format keeps palantir-java-format's style apart from bug fixes.
- Every other option reformats code that 21.1.x formatted: 467 to 630 of the 9,340 JDK files, and 75 to 104 of this repository's 213 (Measurements).

## Alternatives Considered

### B. No limit for method chains
- Pros: a chain stays on one line whenever the line fits, as in google-java-format; the layout no longer depends on what stands before the chain; no file gets longer, the JDK 1,875 lines shorter; #335's arguments that break anyway move below the `=` instead.
- Cons: 630 JDK files and half of this repository's change; a builder or a stream of up to 120 columns goes onto one line, the case palantir-java-format made the rule for; the output differs from palantir-java-format's in a rule, not a bug.
- Rejected: it drops a documented rule of the style, and reformats 630 JDK files.

### C. Another column: 90, 100 or 110
- Pros: long builders stay broken.
- Cons: 467 to 629 JDK files change, most of B's; the boundary only moves, so #340 comes back for longer lines; still depends on the position of the chain.
- Rejected: nearly as many files as B, and #340's layouts come back on longer lines.

### D. The limit only for chains of N calls or more
- Pros: keeps the rule for builders, where it was meant to apply.
- Cons: with N = 3, 507 files change and #340's own example, four calls, stays broken; with N = 5, 615 files change, almost all of B's; the count of calls is a second arbitrary number.
- Rejected: the count that fixes #340 changes nearly as many files as B, and adds a second arbitrary number.

### E. Counting from the start of the chain instead of column 0
- Pros: the layout no longer depends on what stands before the chain; very long chains stay broken.
- Cons: a rough prototype, which counts from wherever `Level` starts its check, changes 626 JDK files, about the same as B: hardly any chain that fits has 80 characters before its last dot. Done properly, `Level` would need the start of the chain in every partial-inlining path, where it now gets only the column of the remaining docs.
- Rejected: about as many files as B, for more code in `Level`.

## Consequences

- **Output.** Nothing formats differently, so the version does not move and the site stays as it is: the Style page already describes the rule.
- **Tests.** `ojf-issue-340-chain-past-column-80` holds #340's examples in their present layout: below the `=` after an assignment, a field and a cast, one call per line after `return` and in an argument. `ojf-issue-340-boundary` puts the last dot of a chain after 80 characters, where the chain stays on the line, and after 81, where it breaks, after a local variable, with a cast and without, and after `return`. Dropping the limit fails both; moving it by one column fails the boundary case.
- **#340** is closed as not planned, with these measurements in a comment.
- The limit keeps breaking statements around short chains, as in Context. Changing it later changes the output, and with it the minor version.

## Checks

- With `METHOD_CHAIN_COLUMN_LIMIT = Integer.MAX_VALUE` both new cases fail, in all three line endings, in `FormatterCasesJava17Test` and `FormatterCasesJava21Test`, and with 79 or 81 the boundary case does; with 80 they pass.
- `./gradlew check` passes.
