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

import static java.util.stream.Collectors.joining;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.palantir.javaformat.java.JavacTokens.RawTok;
import com.sun.tools.javac.parser.Tokens.TokenKind;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Tests the toks that {@link JavaInput} builds from javac's tokens, in the shape of each JDK. From JDK 23 on, javac
 * hands a run of {@code ///} lines over as one comment, and before 23 as one comment per line. The tests give javac's
 * tokens either shape, so both are covered on any JDK, and the toks have to come out the same.
 */
final class JavaInputTest {

    /** A line break and the blanks, tabs and form feeds that javac skips before the next line of a run. */
    private static final Pattern LINE_BREAK_AND_INDENTATION = Pattern.compile("(?:\r\n|\r|\n)[ \t\f]*");

    @Test
    void reusesTheTokenListWhenNoTrailingCommentNeedsSplitting() {
        var text = "; // trailing\n/// first\n/// second";
        var tokens = List.of(
                new RawTok(TokenKind.SEMI, 0, 1),
                new RawTok(null, 1, 2),
                new RawTok(null, 2, 13),
                new RawTok(null, 13, 14),
                new RawTok(null, 14, text.length()));

        assertThat(JavaInput.splitTrailingLineComments(text, tokens)).isSameAs(tokens);
    }

    @Test
    void aLineOfARunAfterCodeInAnotherColumnIsACommentOfItsOwn() throws Exception {
        var text = """
            class T {
                int x; /// first line of a trailing doc comment
                /// second line
                int y;
            }
            """;

        assertThat(comments(text)).containsExactly("/// first line of a trailing doc comment", "/// second line");
    }

    @Test
    void linesOfARunAfterCodeInTheColumnOfItsFirstLineContinueIt() throws Exception {
        var text = """
            class T {
                int x; /// first line
                       /// second line
                       ///  third line
                int y;
            }
            """;

        assertThat(comments(text))
                .containsExactly("/// first line\n           /// second line\n           ///  third line");
    }

    @Test
    void longTrailingCommentsKeepTheirOwnTextAndLeaveTheFollowingWhitespaceAlone() throws Exception {
        var first = "/// first" + "\r\n       /// more".repeat(1_000);
        var second = "// second\n       // last";
        var text = "int x; " + first + "\r\n\r\nint y; " + second;

        assertThat(comments(text)).containsExactly(first, second);
        var toks = JavaInput.buildToks(text, Set.of());
        assertThat(toks.stream().map(JavaInput.Tok::getOriginalText).collect(joining()))
                .isEqualTo(text);
    }

    // RemoveUnusedImports has no toks where it deletes a comment, and must delete what is one comment here.
    @ParameterizedTest
    @ValueSource(
            strings = {
                "int x; // first\n       // second\n       // third\nint y;",
                "int x; // first\r\n       // second\r\nint y;",
                "int x; // first\r       // second\rint y;",
                "int x; // first\n       // at the end of the file",
                "int x; // at the end of the file",
                "int x;\t// first\n\t \f\t   // second\n",
                "int x; /* a */ // first\n               // second\n",
                "int x; // first\n      // one column to the left\n",
                "int x; // first\n\n       // below a blank line\n",
                "int x; // first\n       /// of another kind\n",
                "int x; /// first\n       /// second\n",
                "int x; /// first\n       // of another kind\n",
                "int x; // first\n       //$NON-NLS-1$\n",
                "int x; //$NON-NLS-1$\n       // separate\n"
            })
    void endOfLineCommentIsTheEndOfItsTok(String text) throws Exception {
        var start = text.indexOf("//");

        assertThat(text.substring(start, JavaInput.endOfLineComment(text, start)))
                .isEqualTo(comments(text).stream()
                        .filter(comment -> comment.startsWith("//"))
                        .findFirst()
                        .orElseThrow());
    }

    @Test
    void nonNlsMarkersNeitherStartNorContinueATrailingCommentRun() throws Exception {
        var text = """
            int x; //$NON-NLS-1$
                   // separate
            int y; // first
                   // second
                   //$NON-NLS-2$
            """;

        assertThat(comments(text))
                .containsExactly("//$NON-NLS-1$", "// separate", "// first\n       // second", "//$NON-NLS-2$");
    }

    @Test
    void nonNlsMarkersBeforeTrailingBlanksDoNotStartATrailingCommentRunEither() throws Exception {
        var text = "int x; //$NON-NLS-1$ \n       // separate\n";

        assertThat(comments(text)).containsExactly("//$NON-NLS-1$ ", "// separate");
    }

    @ParameterizedTest
    @ValueSource(strings = {"\n", "\r\n", "\r"})
    void aRunAfterCodeStopsAtTheFirstDifferentColumn(String lineBreak) throws Exception {
        // The line after that is not a trailing comment, so the line below it does not continue it, in whatever
        // column it starts.
        var text = """
            class T {
                int x; /// first line
                       /// second line
                /// a comment of its own
                       /// in the column again
                int y;
            }
            """.replace("\n", lineBreak);

        assertThat(comments(text))
                .containsExactly(
                        "/// first line" + lineBreak + "           /// second line",
                        "/// a comment of its own",
                        "/// in the column again");
    }

    @Test
    void aLineWithMoreSlashesDoesNotContinueARunAfterCode() throws Exception {
        // javac takes a line of four slashes into the run, but a line comment continues a trailing one only with the
        // same slashes.
        var text = """
            class T {
                int x; /// three slashes
                       //// four slashes
                int y; //// four slashes
                       /// three slashes
            }
            """;

        assertThat(comments(text))
                .containsExactly("/// three slashes", "//// four slashes", "//// four slashes", "/// three slashes");
    }

    @Test
    void tabsAndFormFeedsInTheIndentationCountTowardsTheColumn() throws Exception {
        for (var indent : List.of("\t      ", "\f      ")) {
            var text = "int x; /// first\n" + indent + "/// second\n";

            assertThat(comments(text)).containsExactly("/// first\n" + indent + "/// second");
        }
    }

    @Test
    void aRunCanEndAtTheEndOfTheFileWithoutALineBreak() throws Exception {
        assertThat(comments("class T {} /// first\n           /// second"))
                .containsExactly("/// first\n           /// second");
        assertThat(comments("class T {} /// first\n/// second")).containsExactly("/// first", "/// second");
    }

    @Test
    void aRunAfterAnImportIsSplitWhenLexingStopsAtTheClass() throws Exception {
        var text = """
            import java.util.List; /// import
            /// class
            class T {
                List<?> xs; /// not lexed
            }
            """;

        assertThat(comments(text, Set.of(TokenKind.CLASS))).containsExactly("/// import", "/// class");
    }

    @Test
    void aBlockCommentAfterCodeKeepsItsLineBreaks() throws Exception {
        var text = "int x; /* first\r\n       /// second */\n";
        assertThat(comments(text)).containsExactly("/* first\r\n       /// second */");
    }

    @Test
    void aMergedRunReportsTheEscapedLineBreakAfterAnOrdinaryEscape() {
        var text = "/// \\u221e\\uuu000D    /// next";
        var run = new RawTok(null, 0, text.length());

        assertThatThrownBy(() -> JavaInput.buildToks(text, Set.of(), tokens -> List.of(run)))
                .isInstanceOf(FormatterException.class)
                .hasMessage("1:11: error: Unicode escapes not allowed in whitespace or comment delimiters");
    }

    @Test
    void aRunOnLinesOfItsOwnStaysOneComment() throws Exception {
        var text = """
            class T {
                /// first line
                  /// second line
                int x;
            }
            """;

        assertThat(commentsIn(toks(text, Set.of(), JavaInputTest::oneCommentPerRun)))
                .containsExactly("/// first line\n      /// second line");
    }

    /**
     * The comments of {@code text}, which come out the same whether javac hands the {@code ///} lines over as one
     * comment per line or as one comment per run.
     */
    private static List<String> comments(String text) throws FormatterException {
        return comments(text, Set.of());
    }

    private static List<String> comments(String text, Set<TokenKind> stopTokens) throws FormatterException {
        var perRun = toks(text, stopTokens, JavaInputTest::oneCommentPerRun);
        var perLine = toks(text, stopTokens, JavaInputTest::oneCommentPerLine);
        assertThat(describe(perRun)).containsExactlyElementsOf(describe(perLine));
        return commentsIn(perRun);
    }

    private static List<String> commentsIn(List<JavaInput.Tok> toks) {
        return toks.stream()
                .filter(JavaInput.Tok::isComment)
                .map(JavaInput.Tok::getOriginalText)
                .toList();
    }

    private static List<JavaInput.Tok> toks(
            String text, Set<TokenKind> stopTokens, BiFunction<String, List<RawTok>, List<RawTok>> shape)
            throws FormatterException {
        return JavaInput.buildToks(text, stopTokens, rawToks -> shape.apply(text, rawToks));
    }

    private static List<String> describe(List<JavaInput.Tok> toks) {
        return toks.stream().map(tok -> tok + " kind=" + tok.kind()).toList();
    }

    /** javac's tokens as JDK 23 and later lex them: each run of {@code ///} lines is one comment. */
    private static List<RawTok> oneCommentPerRun(String text, List<RawTok> rawToks) {
        var result = new ArrayList<RawTok>();
        for (var rawTok : rawToks) {
            var n = result.size();
            if (n >= 2
                    && startsWith(text, result.get(n - 2), "///")
                    && LINE_BREAK_AND_INDENTATION
                            .matcher(text)
                            .region(result.get(n - 1).pos(), result.get(n - 1).endPos())
                            .matches()
                    && startsWith(text, rawTok, "///")) {
                var first = result.get(n - 2);
                result.subList(n - 2, n).clear();
                result.add(new RawTok(null, first.pos(), rawTok.endPos()));
            } else {
                result.add(rawTok);
            }
        }
        return result;
    }

    /** javac's tokens as JDK 22 and earlier lex them: each {@code ///} line is a comment of its own. */
    private static List<RawTok> oneCommentPerLine(String text, List<RawTok> rawToks) {
        var result = new ArrayList<RawTok>();
        for (var rawTok : rawToks) {
            if (!startsWith(text, rawTok, "//")) {
                result.add(rawTok);
                continue;
            }
            var lineBreaks = LINE_BREAK_AND_INDENTATION.matcher(text).region(rawTok.pos(), rawTok.endPos());
            var lineStart = rawTok.pos();
            while (lineBreaks.find()) {
                result.add(new RawTok(null, lineStart, lineBreaks.start()));
                result.add(new RawTok(null, lineBreaks.start(), lineBreaks.end()));
                lineStart = lineBreaks.end();
            }
            result.add(new RawTok(null, lineStart, rawTok.endPos()));
        }
        return result;
    }

    /** Whether {@code rawTok} is a comment that starts with {@code slashes}. */
    private static boolean startsWith(String text, RawTok rawTok, String slashes) {
        return rawTok.kind() == null && text.startsWith(slashes, rawTok.pos());
    }
}
