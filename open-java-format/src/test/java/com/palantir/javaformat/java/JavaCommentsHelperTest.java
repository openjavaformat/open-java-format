/*
 * (c) Copyright 2026 Palantir Technologies Inc. All rights reserved.
 *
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

import static org.assertj.core.api.Assertions.assertThat;

import com.palantir.javaformat.java.JavaFormatterOptions.Style;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Tests comment rewriting against the comment toks javac produces, without needing the JDK that produces them. From
 * JDK 23 on, a run of {@code ///} markdown lines (JEP 467) arrives as a single comment tok whose lines after the first
 * carry their source indentation; before 23 each {@code //} line is its own tok. Building the tok directly covers the
 * multi-line shape on any JDK.
 */
final class JavaCommentsHelperTest {

    private static final int COLUMN = 4;

    /** Rewrites a comment tok that sits at column {@link #COLUMN}, as javac 23 or later would report it. */
    private static String rewrite(String commentText, Style style) throws FormatterException {
        JavaFormatterOptions options =
                JavaFormatterOptions.builder().style(style).build();
        JavaInput.Tok tok = new JavaInput.Tok(0, commentText, commentText, 0, COLUMN, false, null);
        // The helper reads the line separator and the index of the first code token from the input. Any input whose
        // first token has index 0 will do: the tok above then counts as a comment inside the code, which is wrapped.
        JavaInput input = new JavaInput("class T {}\n");
        return new JavaCommentsHelper(input, options).rewrite(tok, options.maxLineLength(), COLUMN);
    }

    /**
     * Rewrites a comment tok with the given index at column 0 of a file whose first line of code comes after three
     * comments, so toks 0 to 2 are in the header where JBang reads its directives.
     */
    private static String rewriteInHeader(String commentText, int index) throws FormatterException {
        var options = JavaFormatterOptions.builder().style(Style.OJF).build();
        var tok = new JavaInput.Tok(index, commentText, commentText, 0, 0, false, null);
        // Every JDK hands a `//` line over as a tok of its own, so the first code token has index 3 on all of them.
        var input = new JavaInput("// 1\n// 2\n// 3\nclass T {}\n");
        return new JavaCommentsHelper(input, options).rewrite(tok, options.maxLineLength(), 0);
    }

    /** A run of {@code ///} lines, indented as javac reports it, with {@code body} as the second line's text. */
    private static String markdownRun(String body) {
        return "/// Summary line.\n" + " ".repeat(COLUMN) + "/// " + body;
    }

    private static String wordsOfLength(int length) {
        StringBuilder sb = new StringBuilder();
        while (sb.length() < length) {
            sb.append(sb.length() == 0 ? "" : " ").append("word");
        }
        return sb.substring(0, length);
    }

    /**
     * A line comment that is too long by {@code word} and the word {@code tail} after it: {@code word} starts where
     * the line reaches the limit, right after a blank, so the line is wrapped just before it unless something forbids
     * that.
     */
    private static String lineReachingTheLimitAt(String prefix, String word) {
        var budget = Style.OJF.maxLineLength() - COLUMN;
        var line = new StringBuilder(prefix + " " + wordsOfLength(budget - prefix.length() - 2));
        // The word before `word` must end right before its blank.
        line.setCharAt(line.length() - 1, 'x');
        return line.append(' ').append(word).append(" tail").toString();
    }

    /**
     * A line like {@link #lineReachingTheLimitAt}'s whose last word before {@code word} is {@code before}: the line is
     * wrapped right after {@code before} unless something forbids that.
     */
    private static String lineReachingTheLimitAfter(String prefix, String before, String word) {
        var line = lineReachingTheLimitAt(prefix, word);
        var blank = line.length() - (" " + word + " tail").length();
        return line.substring(0, blank - before.length() - 1) + " " + before + line.substring(blank);
    }

    /** The lines of a comment tok that sits at column {@link #COLUMN}, without their indentation. */
    private static List<String> rewrittenLines(String commentText) throws FormatterException {
        return rewrite(commentText, Style.OJF).lines().map(String::trim).toList();
    }

    @Test
    void everyWrappedLineKeepsTheSlashPrefix() throws Exception {
        // Before the fix the prefix was read from the untrimmed continuation line, came back empty, and the
        // overflow was emitted as bare code -- which stops being a comment at all.
        String rewritten = rewrite(markdownRun(wordsOfLength(140) + " @Deprecated"), Style.OJF);

        assertThat(rewritten).contains("\n");
        assertThat(rewritten.lines()).allSatisfy(line -> assertThat(line.trim()).startsWith("///"));
        assertThat(rewritten).doesNotContain("\n    @Deprecated");
    }

    @Test
    void aContinuationLineAtTheLimitIsNotWrapped() throws Exception {
        // The line's visual width is COLUMN + its trimmed length, so the budget is maxLineLength - COLUMN.
        int budget = Style.OJF.maxLineLength() - COLUMN;
        String body = wordsOfLength(budget - "/// ".length());

        assertThat(rewrite(markdownRun(body), Style.OJF).lines()).hasSize(2);
    }

    @Test
    void aContinuationLineOverTheLimitIsWrapped() throws Exception {
        int budget = Style.OJF.maxLineLength() - COLUMN;
        String body = wordsOfLength(budget - "/// ".length() + 1);

        assertThat(rewrite(markdownRun(body), Style.OJF).lines()).hasSize(3);
    }

    @Test
    void anUnbreakableTokenIsLeftLong() throws Exception {
        // There is nowhere to break, so the line stays over the limit rather than becoming an empty `///`
        // followed by a bare URL.
        String url = "https://example.com/" + "a".repeat(Style.OJF.maxLineLength());

        String rewritten = rewrite(markdownRun(url), Style.OJF);

        assertThat(rewritten.lines()).hasSize(2);
        assertThat(rewritten).contains("/// " + url);
    }

    @Test
    @SuppressWarnings("FormatStringConcatenation") // Written out like the input, not as a template
    void theMissingSpaceRuleAppliesToEveryLineOfTheRun() throws Exception {
        // Otherwise the same source formats differently depending on whether the running JDK hands the run
        // over as one tok (23 and later) or as one tok per line.
        String rewritten = rewrite("///Summary line.\n" + " ".repeat(COLUMN) + "///More text.", Style.OJF);

        assertThat(rewritten).isEqualTo("/// Summary line.\n" + " ".repeat(COLUMN) + "/// More text.");
    }

    @Test
    void aShellLineKeepsTheRestOfItsRun() throws Exception {
        // From JDK 23 on, the shell line arrives in one tok with the `///` lines after it. Only the shell line stays as
        // written: the next line gets its space after the slashes.
        var rewritten = rewriteInHeader("///usr/bin/env jbang \"$0\" \"$@\" ; exit $?\n///Prints a greeting.", 0);

        assertThat(rewritten).isEqualTo("///usr/bin/env jbang \"$0\" \"$@\" ; exit $?\n/// Prints a greeting.");
    }

    @Test
    void onlyTheFirstLineOfTheFirstTokCanBeAShellCommand() throws Exception {
        var rewritten = rewriteInHeader("///usr/bin/env jbang\n///usr/bin/env java", 0);

        assertThat(rewritten).isEqualTo("///usr/bin/env jbang\n/// usr/bin/env java");
    }

    @Test
    void aShellLineAndItsRunComeOutAsWithATokPerLine() throws Exception {
        // The shell line is longer than the limit and is not wrapped; the line after it is wrapped, and the indented
        // one is moved to the column of the run, as each would be as a tok of its own before JDK 23.
        var lines = List.of(
                "///usr/bin/env jbang \"$0\" \"$@\" ; exit $? # " + "long ".repeat(30) + "end",
                "/// " + wordsOfLength(Style.OJF.maxLineLength()),
                "    ///Indented.");
        var tokPerLine = new ArrayList<String>();
        for (var i = 0; i < lines.size(); i++) {
            tokPerLine.add(rewriteInHeader(lines.get(i).trim(), i));
        }

        var rewritten = rewriteInHeader(String.join("\n", lines), 0);

        assertThat(rewritten).isEqualTo(String.join("\n", tokPerLine));
        assertThat(rewritten.lines()).hasSize(4).first().isEqualTo(lines.get(0));
    }

    @Test
    void aMarkdownLineIsNotWrappedBeforeAWordThatStartsABlock() throws Exception {
        // First on a line, CommonMark reads these as a list item, a block quote, a heading, a thematic break or a
        // setext heading underline, a table delimiter row, a code fence or an HTML block. A line that starts with a
        // pipe is taken for a table row, which is never wrapped, so a wrap does not make one either.
        var words = ("- + * > >= >b # ###### 1. 1) 01. 2. 10) = == --- *** ___ | |-| :-- --: ``` ```java ```` ~~~"
                        + " <div> <div </div> <p> <li> <UL> <pre> <script> <!-- <?xml <!DOCTYPE <![CDATA[")
                .split(" ", -1);

        for (var word : words) {
            var lines = rewrittenLines(lineReachingTheLimitAt("///", word));

            assertThat(lines).as(word).hasSize(2);
            assertThat(lines.get(1))
                    .as(word)
                    .startsWith("/// ")
                    .doesNotStartWith("/// " + word)
                    .endsWith(" " + word + " tail");
        }
    }

    @Test
    void aMarkdownLineStillBreaksBeforeAWordThatOnlyLooksLikeAMarker() throws Exception {
        // A list marker or a heading needs a blank after it, a thematic break and a fence their characters alone, and
        // an HTML tag that is not one of CommonMark's block tags does not break a paragraph.
        var words = "-b -> +1 *b* #1 ####### 2.0 : => `` `code` ~~ <span> <b> <divx> {@link".split(" ", -1);

        for (var word : words) {
            assertThat(rewrittenLines(lineReachingTheLimitAt("///", word)))
                    .as(word)
                    .last()
                    .isEqualTo("/// " + word + " tail");
        }
    }

    @Test
    void onlyAMarkdownLineIsKeptFromBreakingBeforeAMarker() throws Exception {
        // `//` is an ordinary comment, and four or more slashes are not a doc comment either.
        for (var prefix : List.of("//", "////")) {
            assertThat(rewrittenLines(lineReachingTheLimitAt(prefix, "-")))
                    .as(prefix)
                    .last()
                    .isEqualTo(prefix + " - tail");
        }
    }

    @Test
    void theMarkdownRulesApplyToEveryLineOfTheRun() throws Exception {
        var line = lineReachingTheLimitAt("///", "-");

        var lines = rewrittenLines(markdownRun(line.substring("/// ".length())));

        assertThat(lines).hasSize(3);
        assertThat(lines.get(2)).doesNotStartWith("/// -").endsWith(" - tail");
    }

    @Test
    void aMarkdownLineKeepsItsFirstWordAfterItsBlockMarkers() throws Exception {
        // Wrapped right after its `-`, a list item would be empty and its text a paragraph after the list; a line
        // wrapped right after a leading `***` would be a thematic break. Here there is nowhere else to break.
        var url = "https://example.com/" + "a".repeat(Style.OJF.maxLineLength());

        for (var markers : List.of("-", "+", "1.", ">", "> -", "***")) {
            var line = "/// " + markers + " " + url + " tail";

            assertThat(rewrite(line, Style.OJF)).as(markers).isEqualTo(line);
        }
    }

    @Test
    void aMarkdownLineBreaksAfterTheFirstWordOfAListItem() throws Exception {
        var lines = rewrittenLines("/// - " + wordsOfLength(Style.OJF.maxLineLength()));

        assertThat(lines).hasSize(2);
        assertThat(lines.get(0)).startsWith("/// - word word");
    }

    @Test
    void aMarkdownHeadingTableRowOrCodeFenceIsNotWrapped() throws Exception {
        // A heading and a table row end with their line, so the wrapped words would fall out of them, and the words
        // after a code fence are its info string, which the wrap would turn into code.
        var words = wordsOfLength(Style.OJF.maxLineLength()).strip();

        for (var start : List.of("#", "###", "| a |", "```java", "~~~", "> #", "- | a |", "1. ```")) {
            var line = "/// " + start + " " + words;

            assertThat(rewrite(line, Style.OJF)).as(start).isEqualTo(line);
        }
    }

    @Test
    void aMarkdownLineThatStartsAnHtmlBlockInAListItemOrBlockQuoteIsNotWrapped() throws Exception {
        // An HTML block has no lazy continuation lines, so the wrapped words would leave the list item or the block
        // quote. The text of a <pre> is kept as written wherever it is.
        var words = wordsOfLength(Style.OJF.maxLineLength()).strip();

        for (var start : List.of("- <p>", "> <div>", "1. <table>", "> - <!--", "<pre>", "<PRE>", "- <textarea")) {
            var line = "/// " + start + " " + words;

            assertThat(rewrite(line, Style.OJF)).as(start).isEqualTo(line);
        }
        for (var start : List.of("<p>", "<div>", "- <b>", "> <span>", "-<p>")) {
            assertThat(rewrittenLines("/// " + start + " " + words)).as(start).hasSize(2);
        }
    }

    @Test
    void aMarkdownLineThatOnlyLooksLikeAHeadingOrTableRowIsWrapped() throws Exception {
        var words = wordsOfLength(Style.OJF.maxLineLength());

        for (var start : List.of("#hashtag", "#######", "a | b", "`a`")) {
            assertThat(rewrittenLines("/// " + start + " " + words)).as(start).hasSize(2);
        }
    }

    @Test
    void aMarkdownLineIsNotWrappedBeforeABlockTag() throws Exception {
        // First on a line, `@deprecated` is the block tag and deprecates the method; `{@code` stays an inline tag.
        var lines = rewrittenLines(lineReachingTheLimitAt("///", "@deprecated"));

        assertThat(lines).hasSize(2);
        assertThat(lines.get(1)).doesNotStartWith("/// @").endsWith(" @deprecated tail");
        assertThat(rewrittenLines(lineReachingTheLimitAt("///", "{@code")))
                .last()
                .isEqualTo("/// {@code tail");
        assertThat(rewrittenLines(lineReachingTheLimitAt("//", "@deprecated")))
                .last()
                .isEqualTo("// @deprecated tail");
    }

    @Test
    void aMarkdownLineIsNotWrappedBetweenAnInlineTagNameAndItsContent() throws Exception {
        // Javadoc keeps a line break after `{@code` or `{@literal` in the rendered code, so the line breaks before the
        // tag instead. The names of the other tags, a custom one with javac's `.`, `-` and `:` among them, stay with
        // their content too.
        var tags = List.of("{@code", "{@literal", "{@link", "{@linkplain", "{@value", "{@index", "{@a.b-c:d", "{@é");
        for (var tag : tags) {
            assertThat(rewrittenLines(lineReachingTheLimitAfter("///", tag, "value}")))
                    .as(tag)
                    .hasSize(2)
                    .last()
                    .isEqualTo("/// " + tag + " value} tail");
        }
        // A tag can start inside a word, and its content can follow more than one blank, a tab among them.
        for (var before : List.of("x{@code", "({@code", "{@code ", "{@code\t")) {
            assertThat(rewrittenLines(lineReachingTheLimitAfter("///", before, "value}")))
                    .as(before)
                    .last()
                    .isEqualTo("/// " + before + " value} tail");
        }
    }

    @Test
    void aMarkdownLineStillBreaksAfterWhatIsNotAnInlineTagName() throws Exception {
        // A closed tag, a brace and an at sign without a name, a name that starts with a digit, a name that ends
        // before the word does, and an ordinary comment.
        for (var before : List.of("{@code}", "{@", "{@1", "{@code(x", "{@code}x", "@code", "{code")) {
            assertThat(rewrittenLines(lineReachingTheLimitAfter("///", before, "value}")))
                    .as(before)
                    .last()
                    .isEqualTo("/// value} tail");
        }
        assertThat(rewrittenLines(lineReachingTheLimitAfter("//", "{@code", "value}")))
                .last()
                .isEqualTo("// value} tail");
    }

    @Test
    void aMarkdownLineIsNotWrappedAfterABackslash() throws Exception {
        // A backslash at the end of a line is a hard line break, also when the blanks after it are trimmed away.
        for (var blanks : List.of(" ", "  ", "\t ")) {
            var line = lineReachingTheLimitAt("///", "next");
            var next = line.indexOf(" next");
            line = line.substring(0, next - blanks.length()) + "\\" + blanks + line.substring(next + 1);

            var lines = rewrittenLines(line);

            assertThat(lines).as("blanks [%s]", blanks).hasSize(2);
            assertThat(lines.get(0)).as("blanks [%s]", blanks).doesNotEndWith("\\");
            assertThat(lines.get(1)).as("blanks [%s]", blanks).endsWith("\\" + blanks + "next tail");
        }
    }

    @Test
    void aMarkdownLineCanBreakRightAfterAOneLetterFirstWord() throws Exception {
        var url = "https://example.com/" + "a".repeat(Style.OJF.maxLineLength());

        assertThat(rewrittenLines("/// a " + url)).containsExactly("/// a", "/// " + url);
    }

    @Test
    void firstWordLengthCountsWhatAMarkdownWrapKeepsOnTheLine() {
        assertThat(JavaCommentsHelper.firstWordLength("// - foo bar")).isEqualTo("// -".length());
        assertThat(JavaCommentsHelper.firstWordLength("/// - foo bar")).isEqualTo("/// - foo".length());
        assertThat(JavaCommentsHelper.firstWordLength("/// foo - bar baz")).isEqualTo("/// foo -".length());
        assertThat(JavaCommentsHelper.firstWordLength("/// # Heading text")).isEqualTo("/// # Heading text".length());
        assertThat(JavaCommentsHelper.firstWordLength("/// {@code a} b")).isEqualTo("/// {@code a}".length());
        assertThat(JavaCommentsHelper.firstWordLength("/// - {@link A b} c")).isEqualTo("/// - {@link A".length());
        assertThat(JavaCommentsHelper.firstWordLength("// {@code a} b")).isEqualTo("// {@code".length());
    }

    @Test
    void firstWordLengthCountsOnlyTheFirstLineOfARun() {
        // From JDK 23 on, a run of `///` lines after code is one comment; before, its first line is a comment of its
        // own. The code before it has to be laid out the same either way.
        for (var lineBreak : List.of("\n", "\r\n", "\r")) {
            assertThat(JavaCommentsHelper.firstWordLength("/// -" + lineBreak + "    /// more"))
                    .isEqualTo("/// -".length());
            assertThat(JavaCommentsHelper.firstWordLength("/// # H" + lineBreak + "    /// x"))
                    .isEqualTo("/// # H".length());
        }
    }

    @Test
    void anOrdinaryLineCommentStillWraps() throws Exception {
        String rewritten = rewrite("// " + wordsOfLength(140), Style.OJF);

        assertThat(rewritten.lines()).hasSize(2);
        assertThat(rewritten.lines()).allSatisfy(line -> assertThat(line.trim()).startsWith("// "));
    }

    @Test
    void aRunOfNonNlsMarkersIsNeverWrapped() throws Exception {
        // Eclipse reads a marker only on the line of its literal, so a run that reaches past the limit stays as it is
        // instead of being wrapped at a blank into a `// //$NON-NLS-3$` line of its own.
        var run = "//$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$"
                + " //$NON-NLS-8$ //$NON-NLS-9$";

        assertThat(rewrite(run, Style.OJF)).isEqualTo(run);
    }

    @Test
    void addMissingSpacePutsABlankAfterTheSlashesWhateverTheirNumber() {
        assertThat(JavaCommentsHelper.addMissingSpace("//foo")).isEqualTo("// foo");
        assertThat(JavaCommentsHelper.addMissingSpace("///foo")).isEqualTo("/// foo");
        assertThat(JavaCommentsHelper.addMissingSpace("//-- foo")).isEqualTo("// -- foo");
    }

    @Test
    void addMissingSpaceLeavesSpacedCommentsAndIdeMarkersAlone() {
        // A blank, a tab or a Unicode space after the slashes is a space already; the IDE markers are recognised only
        // without one.
        var comments = List.of(
                "// foo",
                "//  two spaces",
                "//\tfoo",
                "//\u00a0no-break space",
                "///\u00a0no-break space",
                "//\u3000ideographic space",
                "//",
                "///",
                "//$NON-NLS-1$ //$NON-NLS-2$",
                "//noinspection unchecked");

        for (var comment : comments) {
            assertThat(JavaCommentsHelper.addMissingSpace(comment)).as(comment).isEqualTo(comment);
        }
    }
}
