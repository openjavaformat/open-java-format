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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.palantir.javaformat.java.JavaFormatterOptions.Style;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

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

    // The lines that continue the comment at the end of an unused import's line in its column, as the formatter wraps a
    // comment too long for its line, are the same comment to JavaInput, and go with the import too (#392).
    @Test
    void linesThatContinueTheCommentOfAnUnusedImportGoWithIt() throws FormatterException {
        var input = """
            import com.foo.Unused1; // the first,
                                    // on three
                                    // lines
            import com.foo.Used; // the used one,
                                 // on two lines
            import com.foo.Unused2; /* the second */ // on two
                                                     // lines

            public class TestBug {
                Used used;
            }
            """;
        var expected = """
            import com.foo.Used; // the used one,
                                 // on two lines

            public class TestBug {
                Used used;
            }
            """;

        assertThat(removeUnusedImports(input)).isEqualTo(expected);
        assertThat(removeUnusedImports(input.replace("\n", "\r\n"))).isEqualTo(expected.replace("\n", "\r\n"));
    }

    // A line comment that is not in the column of the one above it is a comment of its own, about what is below it.
    @Test
    void lineCommentBelowTheCommentOfAnUnusedImportStays() throws FormatterException {
        var input = """
            import com.foo.Unused1; // the first
            // the used one
            import com.foo.Used;
            import com.foo.Unused2; // the second
                                   // one column to the left
            import com.foo.Unused3; // the third
                                     // one column to the right

            public class TestBug {
                Used used;
            }
            """;

        assertThat(removeUnusedImports(input)).isEqualTo("""
            // the used one
            import com.foo.Used;
                                   // one column to the left
                                     // one column to the right

            public class TestBug {
                Used used;
            }
            """);
    }

    // A Markdown doc comment at the end of an unused import's line stays and starts its line, and so do the lines that
    // continue it: in the column it was in, the next run would move them (#392).
    @Test
    void linesOfAMarkdownDocCommentOnTheLineOfAnUnusedImportStartTheirLines() throws FormatterException {
        var input = """
            import com.foo.Used;
            import com.foo.Unused; /// The class,
                                   /// on three
                                   ///  lines.
            public class TestBug {
                Used used;
            }
            """;
        var expected = """
            import com.foo.Used;
            /// The class,
            /// on three
            ///  lines.
            public class TestBug {
                Used used;
            }
            """;

        assertThat(removeUnusedImports(input)).isEqualTo(expected);
        assertThat(removeUnusedImports(input.replace("\n", "\r\n"))).isEqualTo(expected.replace("\n", "\r\n"));
    }

    // Beside an import that stays, the comment does not start its line: its lines stay in one column.
    @Test
    void linesOfAMarkdownDocCommentMoveAsFarAsTheImportsBeforeItWereLong() throws FormatterException {
        var input = """
            import com.foo.Unused1; import com.foo.Used; import com.foo.Unused2; import com.foo.Unused3; /// The class,
                                                                                                         /// on two lines.
            public class TestBug {
                Used used;
            }
            """;

        assertThat(removeUnusedImports(input)).isEqualTo("""
            import com.foo.Used; /// The class,
                                 /// on two lines.
            public class TestBug {
                Used used;
            }
            """);
    }

    // An unused import over two lines takes the line break inside it along, so its comment goes to the line above.
    @Test
    void linesOfAMarkdownDocCommentThatMovesToTheLineAboveStayInItsColumn() throws FormatterException {
        var input = """
            import com.foo.Used; import
                com.foo.Unused; /// The class,
                                /// on two lines.
            public class TestBug {
                Used used;
            }
            """;

        assertThat(removeUnusedImports(input)).isEqualTo("""
            import com.foo.Used; /// The class,
                                 /// on two lines.
            public class TestBug {
                Used used;
            }
            """);
    }

    // The lines of the comment of an unused import go with it. They are not moved with the import before it on its
    // line.
    @Test
    void linesOfTheCommentOfAnUnusedImportAfterAUsedOneGo() throws FormatterException {
        var input = """
            import com.foo.Used; import com.foo.Unused; // unused,
                                                        // on two lines

            public class TestBug {
                Used used;
            }
            """;

        assertThat(removeUnusedImports(input)).isEqualTo("""
            import com.foo.Used;\s
            public class TestBug {
                Used used;
            }
            """);
    }

    // The lines of a comment that does not move keep their indentation, tabs too.
    @Test
    void linesOfACommentThatStaysInItsColumnKeepTheirIndentation() throws FormatterException {
        var rest = "import com.foo.Used; // used,\n"
                + "\t".repeat("import com.foo.Used; ".length())
                + "// on two lines\n\npublic class TestBug {\n    Used used;\n}\n";

        assertThat(removeUnusedImports("import com.foo.Unused;\n" + rest)).isEqualTo(rest);
    }

    // The comment of an import that stays moves when an unused one before it on its line goes, or when one at the
    // end of the line above takes the line break along.
    @Test
    void linesOfTheCommentOfAUsedImportMoveWithIt() throws FormatterException {
        var input = """
            import com.foo.Unused1; import com.foo.Used1; /* the first */ // used one,
                                                                          // on two lines
            import com.foo.Used2; import com.foo.Unused2;
            import com.foo.Used3; // the last one,
                                  // on three
                                  // lines

            public class TestBug {
                Used1 used1;
                Used2 used2;
                Used3 used3;
            }
            """;
        var expected = """
            import com.foo.Used1; /* the first */ // used one,
                                                  // on two lines
            import com.foo.Used2; import com.foo.Used3; // the last one,
                                                        // on three
                                                        // lines

            public class TestBug {
                Used1 used1;
                Used2 used2;
                Used3 used3;
            }
            """;

        assertThat(removeUnusedImports(input)).isEqualTo(expected);
        assertThat(removeUnusedImports(input.replace("\n", "\r\n"))).isEqualTo(expected.replace("\n", "\r\n"));
    }

    // In the column of the comment too: a Markdown doc comment documents what is below it, and a NON-NLS marker is not
    // text that continues the comment.
    @Test
    void commentOfAnotherKindBelowTheCommentOfAnUnusedImportStays() throws FormatterException {
        var input = """
            import com.foo.Unused1; // the first
                                    //$NON-NLS-1$
            import com.foo.Unused2; // the second
                                    /// The class.
            public class TestBug {}
            """;

        assertThat(removeUnusedImports(input)).isEqualTo("""
                                    //$NON-NLS-1$
                                    /// The class.
            public class TestBug {}
            """);
    }

    @Test
    void commentOfAnUnusedImportGoesAtTheEndOfTheFile() throws FormatterException {
        assertThat(removeUnusedImports("import com.foo.Unused; // the first\n                       // and the last"))
                .isEmpty();
    }

    // javac reads Unicode escapes before comments, so an escape can end a comment in the middle of its line, or of what
    // looks like a block comment. What comes after it is code, which went with the import. The layout rejects such a
    // file, and so does this.
    @ParameterizedTest
    @ValueSource(
            strings = {
                "import java.util.List; // one\\u000aclass T {}\n",
                "import java.util.List; // one\\uu000dclass T {}\n",
                "import java.util.List; // one\n                       // two\\u000aclass T {}\n",
                "import java.util.List; /* one \\u002a/ class T {} /* two */\n",
                "import java.util.List; // one\\u000a/* two\nthree */ class T {}\n",
                // Looking for the escape does not stop at the first class keyword, which is not a class here.
                "@A(B.class) package p; import java.util.List; // one\\u000aclass T {}\n",
                // The last line is in a text block, not a line of the comment to move.
                "import java.util.List; import java.util.Map; // one\n"
                        + "                                             // two\\u000aclass T { String s = \"\"\"\n"
                        + "                                             // three\"\"\"; Map m; }\n"
            })
    void unicodeEscapeThatEndsTheCommentOfAnImportIsRejected(String input) {
        assertThatThrownBy(() -> removeUnusedImports(input))
                .isInstanceOf(FormatterException.class)
                .hasMessageContaining("Unicode escapes not allowed in whitespace or comment delimiters");
    }

    @Test
    void unicodeEscapeInTheTextOfTheCommentOfAnUnusedImportGoesWithIt() throws FormatterException {
        assertThat(removeUnusedImports("import java.util.List; /* \\u0041 */ // \\u0042 \\\\u000a\nclass T {}\n"))
                .isEqualTo("class T {}\n");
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

    /** Asserts that each comment of {@code cases}, a list of an import and a comment, keeps its import. */
    private static void assertKeepsImports(List<List<String>> cases) throws FormatterException {
        for (var c : cases) {
            assertWithMessage(c.get(1)).that(keepsImport(c.get(0), c.get(1))).isTrue();
        }
    }

    @Test
    void aMarkdownLinkInAMarkdownDocCommentKeepsItsImport() throws FormatterException {
        // As javac reads them from JDK 23 on: a shortcut, a full and a collapsed reference link to a type or a member,
        // with the types of its parameters, also where the label is spread over two lines.
        assertKeepsImports(List.of(
                List.of("import java.lang.reflect.Field;", "/// Annotation which can be put on a [Field]"),
                List.of("import java.lang.reflect.Method;", "/// See [the method][Method]."),
                List.of("import java.util.List;", "/// See [List][]."),
                List.of("import java.util.Map;", "/// See [Map.Entry#getKey()]."),
                List.of("import java.util.List;", "/// See [#of(List)]."),
                List.of("import java.util.List;", "/// See [#of(List\\[\\])]."),
                List.of("import java.util.Map;", "/// See [#of(List, Map)]."),
                List.of("import java.lang.reflect.Field;", "/// See [List#of(Field...)]."),
                List.of("import java.lang.reflect.Field;", "/// See [List<Field>]."),
                List.of("import java.lang.reflect.Field;", "/// See [ Field ]."),
                List.of("import a.Ab€;", "/// See [Ab€]."),
                List.of("import java.lang.reflect.Field;", "/// See [a [Field] b]."),
                List.of("import java.lang.reflect.Field;", "/// See [Field\\[\\]]."),
                List.of("import java.lang.reflect.Field;", "/// See [List#of(\n/// Field)]."),
                List.of("import java.lang.reflect.Field;", "/// Text.\n/// More text about [Field].")));
    }

    @Test
    void aTagInAMarkdownDocCommentKeepsItsImport() throws FormatterException {
        // A parameter list with blanks in it, as members are usually written, and a reference on the next line.
        assertKeepsImports(List.of(
                List.of("import java.lang.reflect.Field;", "/// See {@link Field}."),
                List.of("import java.lang.reflect.Field;", "/// See {@link Map#put(Object, Field)}."),
                List.of("import java.lang.reflect.Field;", "/// See {@link\n/// Field}."),
                List.of("import java.util.Map;", "/// Like {@linkplain Map#put(Object, Object) put}."),
                List.of("import java.lang.reflect.Modifier;", "/// See {@value Modifier#PUBLIC}."),
                List.of("import java.lang.reflect.Modifier;", "/// See {@value %x Modifier#PUBLIC}."),
                List.of("import java.lang.reflect.Field;", "/// Text {@inheritDoc Field}."),
                List.of("import java.lang.reflect.Method;", "/// Text.\n/// @see Method"),
                List.of("import java.lang.reflect.Field;", "/// Text.\n/// @see #foo(Field, int)"),
                List.of(
                        "import java.nio.file.Path;",
                        "/// Text.\n/// @see Files#copy(Path, Path, java.nio.file.CopyOption...)"),
                List.of("import java.io.IOException;", "/// Text.\n/// @throws IOException if it fails"),
                List.of("import java.io.IOException;", "/// Text.\n/// @exception IOException if it fails"),
                List.of("import java.lang.reflect.Field;", "/// Text.\n/// @serialField f Field the field"),
                List.of("import java.lang.reflect.Field;", "/// <div>\n/// {@link Field}\n/// </div>"),
                List.of("import java.lang.reflect.Field;", "/// See {@link Map<String, Field>}."),
                List.of("import java.lang.reflect.Field;", "/// See {@link Field[]}."),
                List.of("import java.lang.reflect.Field;", "/// Text.\n/// @see Field[]"),
                List.of("import java.lang.reflect.Field;", "/// See [the {@link Field} docs]."),
                List.of("import java.lang.reflect.Field;", "/// See [unclosed and {@link Field}."),
                List.of("import java.lang.reflect.Field;", "/// Text.\n/// @uses Field"),
                List.of("import java.lang.reflect.Field;", "/// Text.\n/// @provides Field with Method")));
    }

    @Test
    void aLinkKeepsItsImportWhateverTheBlocksAroundIt() throws FormatterException {
        // javac reads the link in each of these. A definition holds only for the description or the tag it is in, and
        // a line with text after the destination is no definition; a code span ends on the next line; an indented fence
        // or tag continues the paragraph, and a fence or a <pre> in a list item or a quote ends with it.
        assertKeepsImports(List.of(
                List.of(
                        "import java.lang.reflect.Field;",
                        "/// Text.\n///\n/// [Field]: https://example.com\n///\n/// @return the [Field]"),
                List.of("import java.lang.reflect.Field;", "/// [Field]: the field that is read."),
                List.of("import java.lang.reflect.Field;", "/// See [Field].\n/// [Field]: https://example.com"),
                List.of("import java.lang.reflect.Field;", "/// Use `a\n/// b` and {@link Field} and `c`."),
                List.of("import java.lang.reflect.Field;", "/// Use `a\n/// b` and [Field] and `c`."),
                List.of("import java.lang.reflect.Field;", "/// Text\n///     ```\n///     and [Field]"),
                List.of("import java.lang.reflect.Field;", "/// @param x the value, see\n///     <p>the [Field] docs"),
                List.of("import java.lang.reflect.Field;", "/// - ```\n///   code\n/// [Field]"),
                List.of("import java.lang.reflect.Field;", "/// > <pre>\n/// > code\n///\n/// See [Field]."),
                List.of("import java.lang.reflect.Field;", "/// {@snippet :\n/// int x;\n/// } See [Field]."),
                List.of("import java.lang.reflect.Field;", "/// See [Field](the field).")));
    }

    @Test
    void aLinkKeepsItsImportAlsoWhereJavacReadsNone() throws FormatterException {
        // The formatter reads the links of a `///` comment without its blocks, its code spans and its definitions: it
        // cannot tell all of them as CommonMark does, and reading less than javac would make the imports depend on the
        // JDK. So these keep their import too, which javac would let go, on every JDK alike.
        assertKeepsImports(List.of(
                List.of("import java.lang.reflect.Field;", "/// See `[Field]` and ``{@link Field}``."),
                List.of("import java.lang.reflect.Field;", "/// ```\n/// [Field]\n/// ```"),
                List.of("import java.lang.reflect.Field;", "/// Text.\n///\n///     [Field]"),
                List.of("import java.util.Map;", "/// - Item.\n///\n///     More about [#of(Map)]."),
                List.of("import java.lang.reflect.Field;", "/// {@snippet :\n/// [Field]\n/// }"),
                List.of("import java.lang.reflect.Field;", "/// See [Field].\n///\n/// [Field]: https://example.com"),
                List.of("import java.lang.reflect.Field;", "/// See [Field](https://example.com)."),
                List.of("import java.lang.reflect.Field;", "/// <div>\n/// [Field]\n/// </div>")));
    }

    @Test
    void textThatIsNoReferenceKeepsNoImport() throws FormatterException {
        // javac reads none of these as a reference either: a label with blanks or other text in it, an escaped bracket
        // or tag, a `@see` with a string or an HTML link, and text in a comment that is not Markdown.
        var cases = List.of(
                "/// See [a Field].",
                "/// See [Field and more].",
                "/// See [Field!].",
                "/// See [!Field] and [] and [Field.] and [Field#].",
                "/// See [#of(Field] and [Field)] and [Field)(x].",
                "/// See [1Field].",
                "/// See [java.lang.reflect.Field], which names no import.",
                "/// Text \\\n/// @see Field",
                "/// See \\[Field].",
                "/// See \\{@link Field}.",
                "/// Text.\n/// @see \"Field\"",
                "/// Text.\n/// @see <a href=\"https://example.com\">Field</a>",
                "/// Text.\n/// More @see Field in the text.",
                "// See [Field] and {@link Field}.",
                "/* See [Field]. */");

        for (var comment : cases) {
            assertWithMessage(comment)
                    .that(keepsImport("import java.lang.reflect.Field;", comment))
                    .isFalse();
        }
    }

    @Test
    void aLabelThatTheFormatterWrapsKeepsItsImports() throws FormatterException {
        // The formatter wraps the line inside the label, and then fixes the imports of what it wrote, as the command
        // line does: both imports stay, and the next run changes nothing.
        var input = "package p;\n\nimport java.lang.reflect.Field;\nimport java.util.Map;\n\n/// " + "w".repeat(94)
                + " [Map#put(Object, Field)] more.\nclass T {}\n";
        var formatter = Formatter.createFormatter(
                JavaFormatterOptions.builder().style(Style.OJF).build());

        var output = removeUnusedImports(formatter.formatSource(input));

        assertThat(output).contains("[Map#put(Object,\n/// Field)]");
        assertThat(output).contains("import java.lang.reflect.Field;");
        assertThat(output).contains("import java.util.Map;");
        assertThat(removeUnusedImports(formatter.formatSource(output))).isEqualTo(output);
    }

    @Test
    void aVeryLongLabelDoesNotOverflowTheStack() throws FormatterException {
        var comment = "/// [" + "a.".repeat(4000) + "a!]";

        assertThat(keepsImport("import java.lang.reflect.Field;", comment)).isFalse();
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
