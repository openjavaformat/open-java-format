/*
 * Copyright 2016 Google Inc.
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express
 * or implied. See the License for the specific language governing permissions and limitations under
 * the License.
 */

package com.palantir.javaformat.java;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.Truth.assertWithMessage;
import static com.palantir.javaformat.java.RemoveUnusedImports.removeUnusedImports;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

/**
 * {@link RemoveUnusedImports} on its own, where a case under {@code test-cases-java17/imports} cannot show it. A case
 * fixes the imports before it formats, and formatting takes a doubled blank line away by itself, while the command line
 * formats first. A case would also hide a character that the source here writes as an escape.
 */
@Execution(ExecutionMode.CONCURRENT)
final class RemoveUnusedImportsTest {
    // An unused import between blank lines takes one of them with it (#37, from google/google-java-format#1436 and
    // google/google-java-format#1437).
    @Test
    void unusedImportBetweenBlankLinesTakesOneOfThem() throws FormatterException {
        var input = """
            package com.example;

            import static io.grpc.MethodDescriptor.generateFullMethodName;

            /**
             * Javadoc for class.
             */
            public class TestBug {}
            """;

        assertThat(removeUnusedImports(input)).isEqualTo("""
            package com.example;

            /**
             * Javadoc for class.
             */
            public class TestBug {}
            """);
    }

    @Test
    void unusedImportsBetweenBlankLinesTakeOneOfThem() throws FormatterException {
        var input = """
            package com.example;

            import com.foo.Unused1;
            import com.foo.Unused2;

            public class TestBug {}
            """;

        assertThat(removeUnusedImports(input)).isEqualTo("""
            package com.example;

            public class TestBug {}
            """);
    }

    @Test
    void unusedImportAtTheStartTakesTheBlankLineAfterIt() throws FormatterException {
        var input = """
            import com.foo.Unused;

            public class TestBug {}
            """;

        assertThat(removeUnusedImports(input)).isEqualTo("""
            public class TestBug {}
            """);
    }

    // javac leaves an identifier-ignorable character such as the zero-width space out of the name, so the reference is
    // to ArrayList (google/google-java-format#1566).
    @Test
    void javadocReferenceWithAZeroWidthSpaceKeepsItsImport() throws FormatterException {
        var input = """
            import java.util.ArrayList;
            /** {@link Ar\u200BrayList} */
            class Test {}
            """;

        assertThat(removeUnusedImports(input)).isEqualTo(input);
    }

    // The comments at the end of an unused import's line are about it, as ImportOrderer takes them, and go with it.
    @Test
    void commentsOnTheLineOfAnUnusedImportGoWithIt() throws FormatterException {
        var input = """
            import com.foo.Unused1; /* first */ // the first
            import com.foo.Unused2; /* the second,
               on two lines */
            import com.foo.Used;

            public class TestBug {
                Used used;
            }
            """;

        assertThat(removeUnusedImports(input)).isEqualTo("""
            import com.foo.Used;

            public class TestBug {
                Used used;
            }
            """);
    }

    // A doc comment at the end of an unused import's line documents what is below it, and stays.
    @Test
    void javadocOnTheLineOfAnUnusedImportStays() throws FormatterException {
        var input = """
            import com.foo.Used;
            import com.foo.Unused; /** Javadoc for class. */
            public class TestBug {
                Used used;
            }
            """;

        assertThat(removeUnusedImports(input)).isEqualTo("""
            import com.foo.Used;
            /** Javadoc for class. */
            public class TestBug {
                Used used;
            }
            """);
    }

    // The links of a Markdown doc comment keep the imports of the types they name, in a parameter type too, and the
    // import that nothing names goes (google/google-java-format#1566). javac reads such a comment as a doc comment only
    // from JDK 23 on, so the formatter reads its links itself: the imports are the same on every JDK, and in the native
    // image (#344).
    @Test
    void markdownDocCommentLinksKeepTheirImports() throws FormatterException {
        var input = """
            import java.util.ArrayList;
            import java.util.Collection;
            import java.util.Map;
            import java.util.Set;
            /// [ArrayList] [Map.Entry#foo(Collection\\[\\])]
            class Test {}
            """;

        assertThat(removeUnusedImports(input)).isEqualTo("""
            import java.util.ArrayList;
            import java.util.Collection;
            import java.util.Map;
            /// [ArrayList] [Map.Entry#foo(Collection\\[\\])]
            class Test {}
            """);
    }

    /** Whether {@code importDeclaration} stays above a class that only {@code comment} may name. */
    private static boolean keepsImport(String importDeclaration, String comment) throws FormatterException {
        var input = "package p;\n\n" + importDeclaration + "\n\n" + comment + "\nclass T {}\n";
        return removeUnusedImports(input).contains(importDeclaration);
    }

    @Test
    void aMarkdownLinkOrATagInAMarkdownDocCommentKeepsItsImport() throws FormatterException {
        // As javac reads them from JDK 23 on: a shortcut, a full and a collapsed reference link to a type or a member,
        // and the tags that name one.
        var cases = List.of(
                List.of("import java.lang.reflect.Field;", "/// Annotation which can be put on a [Field]"),
                List.of("import java.lang.reflect.Method;", "/// See [the method][Method]."),
                List.of("import java.util.List;", "/// See [List][]."),
                List.of("import java.util.Map;", "/// See [Map.Entry#getKey()]."),
                List.of("import java.util.List;", "/// See [#of(List)]."),
                List.of("import java.util.List;", "/// See [#of(List\\[\\])]."),
                List.of("import java.lang.reflect.Field;", "/// Text.\n/// More text about [Field]."),
                List.of("import java.lang.reflect.Field;", "/// See {@link Field}."),
                List.of("import java.lang.reflect.Field;", "/// See {@linkplain Field the field}."),
                List.of("import java.lang.reflect.Modifier;", "/// See {@value Modifier#PUBLIC}."),
                List.of("import java.lang.reflect.Method;", "/// Text.\n/// @see Method"),
                List.of("import java.io.IOException;", "/// Text.\n/// @throws IOException if it fails"),
                List.of("import java.io.IOException;", "/// Text.\n/// @exception IOException if it fails"));

        for (var c : cases) {
            assertWithMessage(c.get(1)).that(keepsImport(c.get(0), c.get(1))).isTrue();
        }
    }

    @Test
    void aLinkInAnIndentedLineKeepsItsImportAlsoWhereJavacReadsCode() throws FormatterException {
        // javac reads a link in a paragraph of a list item, and the formatter cannot tell such a paragraph from an
        // indented code block. Reading the links of both keeps the imports the same on every JDK.
        assertThat(keepsImport("import java.util.Map;", "/// - Item.\n///\n///     More about [#of(Map)]."))
                .isTrue();
        assertThat(keepsImport("import java.lang.reflect.Field;", "/// Text.\n///\n///     [Field]"))
                .isTrue();
    }

    @Test
    void textThatOnlyLooksLikeALinkKeepsNoImport() throws FormatterException {
        // javac reads none of these as a reference: an inline link, a label that is no reference or has a definition,
        // a link in code or escaped, and text in a comment that is not Markdown.
        var cases = List.of(
                "/// See [Field](https://example.com).",
                "/// See [a Field].",
                "/// See [Field].\n///\n/// [Field]: https://example.com",
                "/// See `[Field]` and ``{@link Field}``.",
                "/// ```\n/// [Field]\n/// ```",
                "/// {@snippet :\n/// [Field]\n/// }",
                "/// See \\[Field].",
                "// See [Field] and {@link Field}.",
                "/* See [Field]. */");

        for (var comment : cases) {
            assertWithMessage(comment)
                    .that(keepsImport("import java.lang.reflect.Field;", comment))
                    .isFalse();
        }
    }

    @Test
    void markdownDocCommentOnTheLineOfAnUnusedImportStays() throws FormatterException {
        var input = """
            import com.foo.Used;
            import com.foo.Unused; /// Markdown doc for class.
            public class TestBug {
                Used used;
            }
            """;

        assertThat(removeUnusedImports(input)).isEqualTo("""
            import com.foo.Used;
            /// Markdown doc for class.
            public class TestBug {
                Used used;
            }
            """);
    }
}
