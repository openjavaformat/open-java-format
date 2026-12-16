/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.palantir.javaformat.java;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.Truth.assertWithMessage;
import static com.palantir.javaformat.java.RemoveUnusedImports.removeUnusedImports;
import static java.util.stream.Collectors.toUnmodifiableSet;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledForJreRange;
import org.junit.jupiter.api.condition.JRE;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

/**
 * {@link RemoveUnusedImports} on what JDK 21 does not parse: module imports, which are final from JDK 25 on, and
 * Markdown doc comments, from JDK 23 on.
 */
@EnabledForJreRange(min = JRE.JAVA_25)
@Execution(ExecutionMode.CONCURRENT)
final class RemoveUnusedImportsJava25Test {
    // Module imports (JEP 511, `import module foo.bar;`) parse to JCModuleImport, a sibling of JCImport rather than a
    // subtype. They must never be reported as unused (see isUnused), and must not crash buildReplacements when mixed
    // with ordinary imports, some used and some not.
    @Test
    void moduleImportStaysAmongOrdinaryImports() throws FormatterException {
        var input = """
            import module java.base;
            import java.util.List;
            import java.util.Map;
            class T { List<String> xs; }
            """;

        assertThat(removeUnusedImports(input)).isEqualTo("""
            import module java.base;
            import java.util.List;
            class T { List<String> xs; }
            """);
    }

    /** The imports of {@link #COMMENTS}, one for each simple name that a comment there names. */
    private static final List<String> IMPORTS = List.of(
            "java.io.IOException",
            "java.lang.reflect.Field",
            "java.lang.reflect.Method",
            "java.lang.reflect.Modifier",
            "java.nio.file.Files",
            "java.nio.file.Path",
            "java.util.List",
            "java.util.Map");

    /** Doc comments that name the types of {@link #IMPORTS} in all the ways javac reads, and some it does not. */
    private static final List<String> COMMENTS = List.of(
            "/// [Field] [the method][Method] [List][] [Map.Entry#getKey()]",
            "/// [#of(List, Map)] [List#of(Field...)] [List<Field>] [ Field ] [a [Method] b]",
            "/// See [List#of(\n/// Field)] and [Map#put(Object,\n/// Method)].",
            "/// {@link Map#put(Object, Field)} {@linkplain Map#put(Object, Object) put} {@value %x Modifier#PUBLIC}",
            "/// See {@link\n/// Field} and {@inheritDoc Method}.",
            """
            /// Text.
            /// @see Files#copy(Path, Path, java.nio.file.CopyOption...)
            /// @throws IOException if it fails\
            """,
            "/// Text.\n/// @exception IOException if it fails\n/// @serialField f Field the field",
            "/// Text.\n///\n/// [Field]: https://example.com\n///\n/// @return the [Field]",
            "/// [Field]: the field that is read.",
            "/// See [Field].\n/// [Field]: https://example.com",
            "/// Use `a\n/// b` and {@link Field} and [Method] and `c`.",
            "/// Text\n///     ```\n///     and [Field]\n///     <div>\n///     and [Method]",
            "/// - ```\n///   code\n/// [Field]\n/// @see Method",
            "/// > ```\n/// > code\n///\n/// See [Field].\n///\n/// > <pre>\n/// > code\n///\n/// See [Method].",
            "/// {@snippet :\n/// int x;\n/// } See [Field].",
            "/// See [Field](the field) and [Method](https://example.com) and `[List]`.",
            "/// <div>\n/// {@link Field} [Method]\n/// </div>",
            "/// ```\n/// [Field] {@link Method}\n/// ```\n///\n///     [List] {@link Map}",
            "/// See [a Field] [Method and more] [List!] \\[Map] \\{@link Path}.",
            "/// Text.\n/// @see \"Field\"\n/// @see <a href=\"https://example.com\">Method</a>",
            "/// - Item.\n///\n///     More about [#of(Map)].\n///\n///   - [Field]\n///\n///         {@link Method}",
            "/// See {@link Map<String, Field>} and [unclosed and {@link Method}.",
            "/// Text.\n/// @uses Field\n/// @provides Method with List",
            "/// See [!Field] [] [Method.] [List#] [#of(Map] [Path)] [java.lang.reflect.Field].",
            "/// Text \\\n/// @see Field",
            "/// See [the {@link Field} docs] and {@link Method[]} and [List\\[\\]] and [1Map] and [Path)(x].");

    // javac reads the references of a `///` comment from JDK 23 on, and the formatter reads them itself on every JDK.
    // Every import that javac keeps the formatter's own reading must keep as well, or the imports would depend on the
    // JDK that runs the formatter: the native image runs on JDK 25, and the formatter runs on JDK 21 too (#344).
    @Test
    void theFormattersOwnReadingKeepsEveryImportThatJavacKeeps() throws FormatterException {
        var imports =
                String.join("\n", IMPORTS.stream().map(i -> "import " + i + ";").toList());
        for (var comment : COMMENTS) {
            var input = "package p;\n\n" + imports + "\n\n" + comment + "\nclass T {}\n";
            var output = removeUnusedImports(input);
            var keptByJavacAndTheFormatter = IMPORTS.stream()
                    .filter(i -> output.contains("import " + i + ";"))
                    .map(i -> i.substring(i.lastIndexOf('.') + 1))
                    .collect(toUnmodifiableSet());

            var names = IMPORTS.stream()
                    .map(i -> i.substring(i.lastIndexOf('.') + 1))
                    .collect(toUnmodifiableSet());
            var remaining = new HashSet<>(names);
            MarkdownDocReferences.removeReferencedNames(input, JavaInput.buildToks(input, Set.of()), remaining);
            var keptByTheFormatter = new HashSet<>(names);
            keptByTheFormatter.removeAll(remaining);

            assertWithMessage(comment).that(keptByTheFormatter).containsAtLeastElementsIn(keptByJavacAndTheFormatter);
        }
    }
}
