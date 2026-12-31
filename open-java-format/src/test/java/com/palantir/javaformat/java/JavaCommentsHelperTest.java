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

    /** A line of code longer than the limit. */
    private static final String CODE =
            "var client = Client.builder().endpoint(URI.create(\"https://example.com/api/v2\"))"
                    + ".timeout(Duration.ofSeconds(30)).build();";

    /** Rewrites a comment tok that sits at column {@link #COLUMN}, as javac 23 or later would report it. */
    private static String rewrite(String commentText, Style style) throws FormatterException {
        // Code starts at index 0, so the comment is outside the JBang header.
        return rewrite(commentText, style, "class T {}\n", 0, COLUMN);
    }

    private static String rewriteInHeader(String commentText, int index) throws FormatterException {
        // Each // line gets its own tok on every JDK, so indices 0 to 2 are in the header.
        return rewrite(commentText, Style.OJF, "// 1\n// 2\n// 3\nclass T {}\n", index, 0);
    }

    private static String rewrite(String commentText, Style style, String source, int index, int column)
            throws FormatterException {
        var options = JavaFormatterOptions.builder().style(style).build();
        var tok = new JavaInput.Tok(index, commentText, commentText, 0, column, false, null);
        return new JavaCommentsHelper(new JavaInput(source), options).rewrite(tok, options.maxLineLength(), column);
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
    void onlyTheFirstLineOfTheFirstTokCanBeAShellCommand() throws Exception {
        assertThat(rewriteInHeader("""
            ///usr/bin/env jbang "$0" "$@" ; exit $?
            ///usr/bin/env jbang "$0" "$@" ; exit $?\
            """, 0)).isEqualTo("""
                ///usr/bin/env jbang "$0" "$@" ; exit $?
                /// usr/bin/env jbang "$0" "$@" ; exit $?\
                """);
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
        assertThat(rewritten.lines()).hasSize(4).startsWith(lines.get(0)).endsWith("/// Indented.");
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
    void aMarkdownLineIsNotWrappedInsideACodeSpan() throws Exception {
        // The code span reaches past the limit, so the line breaks before it rather than at a blank inside it.
        var budget = Style.OJF.maxLineLength() - COLUMN;
        var words = new StringBuilder("/// " + wordsOfLength(budget - "/// ".length() - 7));
        words.setCharAt(words.length() - 1, 'x');
        var line = words + " `a b c d e f` tail";

        var lines = rewrittenLines(line);

        assertThat(lines).hasSize(2);
        assertThat(lines.get(1)).isEqualTo("/// `a b c d e f` tail");
    }

    @Test
    void aMarkdownLineCanBreakRightAfterACodeSpan() throws Exception {
        var budget = Style.OJF.maxLineLength() - COLUMN;
        var words = new StringBuilder("/// " + wordsOfLength(budget - "/// ".length() - "`a b`".length() - 1));
        words.setCharAt(words.length() - 1, 'x');
        var line = words + " `a b` tail";

        assertThat(rewrittenLines(line)).containsExactly(words + " `a b`", "/// tail");
    }

    @Test
    void aCodeSpanBeforeASnippetIsNotSplitSoTheNextRunGivesTheSameLines() throws Exception {
        // The first two fences of the first line make a code span that reaches past the limit, so the snippet after it
        // is a tag and its body is kept. Split inside the span, the second fence would pair with the third on the next
        // run and hide the tag, and the body would be wrapped.
        var budget = Style.OJF.maxLineLength() - COLUMN;
        var span = new StringBuilder("/// Fences: ``` ");
        while (span.length() < budget - 2) {
            span.append("x ");
        }
        var first = rewrittenRun(span + "``` see {@snippet : ```", "/// " + CODE, "/// }");

        assertThat(first).contains("/// " + CODE);
        assertThat(rewrittenRun(first.toArray(String[]::new))).isEqualTo(first);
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

    /**
     * Rewrites {@code lines}, a run of {@code ///} lines at column {@link #COLUMN} of a class, as one comment tok, as
     * javac 23 and later hand it over, and as one tok per line, as earlier javac does. Both must come out the same,
     * whichever JDK lexes the class for the helper.
     */
    private static List<String> rewrittenRun(String... lines) throws FormatterException {
        var indentation = " ".repeat(COLUMN);
        var run = String.join("\n" + indentation, lines);
        var source = "class T {\n" + indentation + run + "\n" + indentation + "void m() {}\n}\n";
        var options = JavaFormatterOptions.builder().style(Style.OJF).build();
        var helper = new JavaCommentsHelper(new JavaInput(source), options);
        var position = source.indexOf("///");

        var oneTok = helper.rewrite(
                new JavaInput.Tok(0, run, run, position, COLUMN, false, null), options.maxLineLength(), COLUMN);
        var tokPerLine = new ArrayList<String>();
        for (var line : lines) {
            var tok = new JavaInput.Tok(0, line, line, position, COLUMN, false, null);
            tokPerLine.add(helper.rewrite(tok, options.maxLineLength(), COLUMN));
            position += line.length() + 1 + COLUMN;
        }

        assertThat(String.join("\n" + indentation, tokPerLine)).isEqualTo(oneTok);
        return oneTok.lines().map(String::strip).toList();
    }

    /** {@link #rewrittenRun} of the lines of {@code run}, a text block, as a text block again. */
    private static String rewrittenText(String run) throws FormatterException {
        return String.join("\n", rewrittenRun(run.split("\n"))) + "\n";
    }

    /**
     * Rewrites {@code comment}, a text block of {@code ///} lines that starts a file, as one comment tok, as javac 23
     * and later hand it over, and as one tok per line, as earlier javac does; both, and the flat text of the one tok,
     * must come out the same.
     */
    private static String rewrittenHeader(String comment) throws FormatterException {
        var options = JavaFormatterOptions.builder().style(Style.OJF).build();
        var helper = new JavaCommentsHelper(new JavaInput(comment + "class Hello {}\n"), options);
        var text = comment.substring(0, comment.length() - 1);
        var oneTok = new JavaInput.Tok(0, text, text, 0, 0, false, null);
        var rewritten = helper.rewrite(oneTok, options.maxLineLength(), 0);
        var tokPerLine = new ArrayList<String>();
        var position = 0;
        var index = 0;
        for (var line : text.split("\n")) {
            var tok = new JavaInput.Tok(index++, line, line, position, 0, false, null);
            tokPerLine.add(helper.rewrite(tok, options.maxLineLength(), 0));
            position += line.length() + 1;
        }

        assertThat(String.join("\n", tokPerLine)).isEqualTo(rewritten);
        assertThat(helper.flatText(oneTok)).isEqualTo(rewritten);
        return rewritten + "\n";
    }

    /** The flat text of {@code comment}, a comment tok of {@code source}, the first that starts with its text. */
    private static String flatText(String source, String comment) throws FormatterException {
        var options = JavaFormatterOptions.builder().style(Style.OJF).build();
        var tok = new JavaInput.Tok(1, comment, comment, source.indexOf(comment), 0, false, null);
        return new JavaCommentsHelper(new JavaInput(source), options).flatText(tok);
    }

    @Test
    void aCodeLineOfARunIsNotWrapped() throws Exception {
        // Javadoc shows code as it is written, so a wrap would change the example, and the continuation of an indented
        // code line would not even be code.
        var text = lineReachingTheLimitAt("///", "next");
        var wrapped = rewrittenLines(text);

        assertThat(rewrittenRun("/// ```java", "/// " + CODE, "/// ```", text))
                .containsExactly("/// ```java", "/// " + CODE, "/// ```", wrapped.get(0), wrapped.get(1));
        assertThat(rewrittenRun("/// Builds the client:", "///", "///     " + CODE, "///", text))
                .containsExactly(
                        "/// Builds the client:", "///", "///     " + CODE, "///", wrapped.get(0), wrapped.get(1));
        assertThat(rewrittenRun("/// {@snippet :", "/// " + CODE, "/// }", "/// <pre>", "/// " + CODE, "/// </pre>"))
                .containsExactly("/// {@snippet :", "/// " + CODE, "/// }", "/// <pre>", "/// " + CODE, "/// </pre>");
    }

    @Test
    void aLineWithMoreSlashesInACodeBlockIsNotWrappedEither() throws Exception {
        // javac makes it a line of the `///` comment, which javadoc reads with a slash in front.
        var code = "//// " + wordsOfLength(Style.OJF.maxLineLength()).strip();

        assertThat(rewrittenRun("/// ```", code, "/// ```")).containsExactly("/// ```", code, "/// ```");
    }

    @Test
    void aLineWithMoreSlashesInAMarkdownCommentIsNotWrapped() throws Exception {
        // Javadoc reads it as Markdown with a slash in front; continued with four slashes, the text would show a slash.
        var line = "//// " + wordsOfLength(Style.OJF.maxLineLength()).strip();

        assertThat(rewrittenRun("/// Summary.", line)).containsExactly("/// Summary.", line);
    }

    @Test
    void aCommentOfLinesWithMoreSlashesOnlyStillWraps() throws Exception {
        var line = "//// " + wordsOfLength(Style.OJF.maxLineLength()).strip();

        var lines = rewrittenRun(line, "//// More.");

        assertThat(lines).hasSize(3);
        assertThat(lines).allSatisfy(wrapped -> assertThat(wrapped).startsWith("//// "));
    }

    @Test
    void theRunIsReadWithTheSpaceTheWrapperAddsAfterTheSlashes() throws Exception {
        // Written `/// Summary.`, the first line gets a blank, and so does every other line with text (#348): the last
        // line stays indented by four blanks more than the first and is code, which is not wrapped, as on the next run.
        assertThat(rewrittenText("""
            ///Summary.
            ///
            ///    var client = Client.builder().endpoint(URI.create("https://example.com/api/v2")).timeout(Duration.ofSeconds(30)).build();
            """)).isEqualTo("""
                /// Summary.
                ///
                ///     var client = Client.builder().endpoint(URI.create("https://example.com/api/v2")).timeout(Duration.ofSeconds(30)).build();
                """);
    }

    @Test
    void aWrappedMarkdownLineKeepsItsIndentation() throws Exception {
        // Javadoc removes the indentation all lines of the comment share, here five blanks. A continuation right after
        // the slashes would lower it to one, and the other lines would become code.
        var text = "///     " + wordsOfLength(Style.OJF.maxLineLength() - COLUMN - "///     ".length() + 5);

        var lines = rewrittenRun(text, "///     Second line.");

        assertThat(lines).hasSize(3);
        assertThat(lines.get(1)).startsWith("///     word");
        assertThat(lines.get(2)).isEqualTo("///     Second line.");
    }

    @Test
    void aRunWithALineLackingTheBlankGetsOneOnEveryLineWithText() throws Exception {
        // Javadoc removes the indentation that all lines share. A blank after `///text` alone would raise it from 0 to
        // 1, and `code();` would be indented by three blanks instead of four, which is no longer a code block. #348
        assertThat(rewrittenRun("///text", "///", "///    code();"))
                .containsExactly("/// text", "///", "///     code();");
        // A list item's paragraph stays in the item, and a fenced code line keeps its two blanks.
        assertThat(rewrittenRun("///- item", "///", "///  more", "///```", "///  x();", "///```"))
                .containsExactly("/// - item", "///", "///   more", "/// ```", "///   x();", "/// ```");
        // A line that has the blank already gets a second one, so that it keeps its place relative to the others.
        assertThat(rewrittenRun("/// a", "///b", "/// c")).containsExactly("///  a", "/// b", "///  c");
    }

    @Test
    void aRunInWhichNoLineLacksTheBlankStaysAsItIs() throws Exception {
        // An IDE marker and a blank other than U+0020 after the slashes do not lack it.
        assertThat(rewrittenRun("/// text", "///", "///    code();", "///noinspection foo", "///\u00a0bar", "///\tbaz"))
                .containsExactly(
                        "/// text", "///", "///    code();", "///noinspection foo", "///\u00a0bar", "///\tbaz");
    }

    @Test
    void theLinesThatDoNotLackTheBlankGetItWithTheOthers() throws Exception {
        // Each line keeps its indentation relative to the others: javac counts a tab or a no-break space after the
        // slashes as a character like any other.
        assertThat(rewrittenRun("///a", "///noinspection foo", "///\u00a0bar", "///\tbaz"))
                .containsExactly("/// a", "/// noinspection foo", "/// \u00a0bar", "/// \tbaz");
    }

    @Test
    void aRunWithALineOfMoreSlashesStaysAsWritten() throws Exception {
        // javac reads such a line as text that starts with a slash, at no indentation: a blank added to the other lines
        // would move them relative to it, and one added to it would change its text or break up a line of slashes.
        assertThat(rewrittenRun("////////", "///Header", "////////"))
                .containsExactly("////////", "///Header", "////////");
        assertThat(rewrittenRun("/// text", "////foo")).containsExactly("/// text", "////foo");
        // A run of such lines only is not Markdown, and gets the space as a `//` comment does.
        assertThat(rewrittenRun("////foo", "////bar")).containsExactly("//// foo", "//// bar");
    }

    @Test
    void aWrappedLineOfASpacedRunKeepsTheBlank() throws Exception {
        assertThat(rewrittenText("""
            ///The summary of a method that says what it does and goes on until the line is longer than the limit of a line in this file.
            /// More.
            """)).isEqualTo("""
                /// The summary of a method that says what it does and goes on until the line is longer than the limit of a line in
                /// this file.
                ///  More.
                """);
    }

    @Test
    void theShellLineOfAJBangScriptIsNotALineOfTheRunAfterIt() throws Exception {
        // The shell line stays as written and is not Markdown: the lines after it are a run of their own, spaced as a
        // whole, as if the shell line were not there. javac reads it as the first line of that run, at no indentation,
        // so every line of the run is one blank further in for javadoc afterwards: `///   three`, four blanks in, is
        // code. The maintainer chose that price (ADR-008).
        assertThat(rewrittenHeader("""
            ///usr/bin/env jbang "$0" "$@" ; exit $?
            ///text
            ///
            ///   three
            """)).isEqualTo("""
                ///usr/bin/env jbang "$0" "$@" ; exit $?
                /// text
                ///
                ///    three
                """);
    }

    @Test
    void flatTextSpacesTheLinesOfATokAsTheirRunsDo() throws Exception {
        // The run of the trailing comment goes on in a line of its own that is not in its column, and that line lacks
        // the blank: the trailing comment gets one too, as rewrite gives it. #348
        assertThat(flatText("""
            class T {
                int y; ///    code();
                ///b
                void n() {}
            }
            """, "///    code();")).isEqualTo("///     code();");

        // Lines that are not in a run of `///` lines get the space each by itself; the line breaks and the blanks
        // before the slashes stay.
        assertThat(flatText("//a\n    // b\nclass T {}\n", "//a\n    // b")).isEqualTo("// a\n    // b");
        assertThat(flatText("//a\r\n    // b\r\nclass T {}\r\n", "//a\r\n    // b"))
                .isEqualTo("// a\r\n    // b");
        assertThat(flatText("//a\r    // b\rclass T {}\r", "//a\r    // b")).isEqualTo("// a\r    // b");
        assertThat(flatText("///foo\nclass T {}\n", "///foo")).isEqualTo("/// foo");
        assertThat(flatText("////foo\nclass T {}\n", "////foo")).isEqualTo("//// foo");
        assertThat(flatText("//noinspection unchecked\nclass T {}\n", "//noinspection unchecked"))
                .isEqualTo("//noinspection unchecked");
    }

    @Test
    void flatTextLeavesOutTheWhitespaceAtTheEndOfALine() throws Exception {
        assertThat(flatText("// a \t\nclass T {}\n", "// a \t")).isEqualTo("// a");
        assertThat(flatText("//a \n    // b\t\nclass T {}\n", "//a \n    // b\t"))
                .isEqualTo("// a\n    // b");
        assertThat(flatText("// a\n//DEPS\tb:c:1 \t\nclass T {}\n", "//DEPS\tb:c:1 \t"))
                .isEqualTo("//DEPS\tb:c:1");
    }

    @Test
    void tabsBecomeBlanksInTheFlatTextAsInTheRewrittenOne() throws Exception {
        for (var comment : List.of("//\tif (a) {", "//a\tb", "////\ta\tb", "//noinspection\tunchecked")) {
            var flat = flatText("class T {}\n" + comment + "\n", comment);

            assertThat(flat).as(comment).doesNotContain("\t");
            assertThat(rewrite(comment, Style.OJF)).as(comment).isEqualTo(flat);
        }
    }

    @Test
    void tabsStayInAMarkdownRun() throws Exception {
        // A tab makes the line after a blank one code, and code keeps the tabs in it.
        assertThat(rewrittenRun("/// text\ta", "///", "///\tcode\tb", "////\tc"))
                .containsExactly("/// text\ta", "///", "///\tcode\tb", "////\tc");
        // A run of lines with more slashes only is not Markdown.
        assertThat(rewrittenRun("////\ta", "//// b\tc")).containsExactly("////    a", "//// b  c");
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
                "/foo",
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
