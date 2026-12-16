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

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

final class MarkdownLineBreaksTest {

    @Test
    void mayWrapText() {
        var lines = List.of(
                "///",
                "/// text",
                "/// - item",
                "/// > quote",
                "/// #hashtag",
                "/// #######",
                "/// a | b",
                "/// `a`",
                // Outside a container an HTML block of types 2 to 6 takes the words a wrap moves after it.
                "/// <p> text",
                "/// <div>",
                "/// - <b> text",
                "/// > <span> text",
                "///-<p> text");

        for (var line : lines) {
            assertThat(new MarkdownLineBreaks(line).mayWrap()).as(line).isTrue();
        }
    }

    @Test
    void mayNotWrapAHeadingATableRowOrACodeFence() {
        var lines = List.of(
                "/// #",
                "/// # Heading",
                "/// ###### Heading",
                "/// | a |",
                "/// ```java",
                "/// ~~~",
                "/// > # Heading",
                "/// >#",
                "/// - | a |",
                "/// 1. ```");

        for (var line : lines) {
            assertThat(new MarkdownLineBreaks(line).mayWrap()).as(line).isFalse();
        }
    }

    @Test
    void mayNotWrapARawHtmlBlockOrAnHtmlBlockInAContainer() {
        var lines = List.of(
                "/// <pre>",
                "/// <PRE> text",
                "/// <script>",
                "/// - <textarea",
                "/// - <p> text",
                "/// > <div>",
                "/// 1. <table>",
                "/// > - <!--");

        for (var line : lines) {
            assertThat(new MarkdownLineBreaks(line).mayWrap()).as(line).isFalse();
        }
    }

    @Test
    void contentStartIsTheFirstWordAfterTheSlashes() {
        assertThat(new MarkdownLineBreaks("/// foo bar").contentStart()).isEqualTo("/// ".length());
        assertThat(new MarkdownLineBreaks("///   foo").contentStart()).isEqualTo("///   ".length());
    }

    @Test
    void contentStartSkipsTheWordsThatStartABlock() {
        assertThat(new MarkdownLineBreaks("/// - foo").contentStart()).isEqualTo("/// - ".length());
        assertThat(new MarkdownLineBreaks("/// > - 1. foo").contentStart()).isEqualTo("/// > - 1. ".length());
    }

    @Test
    void contentStartIsTheLengthOfALineOfBlockMarkersOnly() {
        for (var line : List.of("///", "/// ", "/// -", "/// ***", "/// - - -")) {
            assertThat(new MarkdownLineBreaks(line).contentStart()).as(line).isEqualTo(line.length());
        }
    }

    @Test
    void mayBreakAtABlankBeforeText() {
        for (var next : List.of("b", "{@code b}", "-b", "2.0")) {
            assertThat(new MarkdownLineBreaks("/// a " + next).mayBreakAt("/// a".length()))
                    .as(next)
                    .isTrue();
        }
    }

    @Test
    void mayNotBreakAtABlankBeforeABlockOrABlockTag() {
        for (var next : List.of("- b", "> b", "# b", "1. b", "@return b", "@")) {
            assertThat(new MarkdownLineBreaks("/// a " + next).mayBreakAt("/// a".length()))
                    .as(next)
                    .isFalse();
        }
    }

    @Test
    void mayNotBreakAfterABackslash() {
        assertThat(new MarkdownLineBreaks("/// a\\ b").mayBreakAt("/// a\\".length()))
                .isFalse();
        assertThat(new MarkdownLineBreaks("/// a\\  b").mayBreakAt("/// a\\ ".length()))
                .isFalse();
    }

    @Test
    void mayNotBreakAfterTheNameOfAnInlineTag() {
        assertThat(new MarkdownLineBreaks("/// a {@code b}").mayBreakAt("/// a {@code".length()))
                .isFalse();
        assertThat(new MarkdownLineBreaks("/// a {@code\t b}").mayBreakAt("/// a {@code\t".length()))
                .isFalse();
    }

    @Test
    void startsBlockForAWordThatStartsABlockFirstOnALine() {
        // A list item, a block quote, a heading, a thematic break or a setext heading underline, a table row or a
        // delimiter row, a code fence or an HTML block.
        var words = ("- + * > >= >b # ###### 1. 1) 01. 2. 10) = == --- *** ___ | |x |-| :-- --: ``` ```java ```` ~~~"
                        + " ~~~~ <div> <div </div> <p> <li> <UL> <pre> <script> <!-- <?xml <!DOCTYPE <![CDATA[")
                .split(" ", -1);

        for (var word : words) {
            assertThat(new MarkdownLineBreaks("/// " + word + " x").startsBlock("/// ".length()))
                    .as(word)
                    .isTrue();
        }
    }

    @Test
    void startsBlockNotForAWordThatOnlyLooksLikeAMarker() {
        var words = "x -b -> ++ +1 *b* #1 ####### 2.0 : => `` `code` ~~ ~~x <span> <b> <divx> {@link @return"
                .split(" ", -1);

        for (var word : words) {
            assertThat(new MarkdownLineBreaks("/// " + word + " x").startsBlock("/// ".length()))
                    .as(word)
                    .isFalse();
        }
    }

    @Test
    void startsBlockNotPastTheEndOfTheLine() {
        assertThat(new MarkdownLineBreaks("/// -").startsBlock("/// -".length()))
                .isFalse();
    }

    @Test
    void endsInBackslashAlsoBeforeBlanks() {
        assertThat(new MarkdownLineBreaks("/// a\\ b").endsInBackslash("/// a\\".length()))
                .isTrue();
        assertThat(new MarkdownLineBreaks("/// a\\  b").endsInBackslash("/// a\\ ".length()))
                .isTrue();
    }

    @Test
    void endsInBackslashNotForOtherText() {
        assertThat(new MarkdownLineBreaks("/// a b").endsInBackslash("/// a".length()))
                .isFalse();
        assertThat(new MarkdownLineBreaks("/// a\\b c").endsInBackslash("/// a\\b".length()))
                .isFalse();
        assertThat(new MarkdownLineBreaks("///").endsInBackslash(0)).isFalse();
        assertThat(new MarkdownLineBreaks("  ").endsInBackslash(2)).isFalse();
    }

    @Test
    void endsInInlineTagNameForTheNameOfAnInlineTagAlsoBeforeBlanks() {
        // javac reads a tag name as a Unicode identifier with `.`, `-` and `:` in it, and a tag can start in a word.
        for (var word : List.of("{@code", "{@literal", "{@link", "{@a.b-c:d", "{@é", "x{@code", "({@code")) {
            var breaks = new MarkdownLineBreaks("/// a " + word + "  b}");

            assertThat(breaks.endsInInlineTagName(("/// a " + word).length()))
                    .as(word)
                    .isTrue();
            assertThat(breaks.endsInInlineTagName(("/// a " + word + " ").length()))
                    .as(word)
                    .isTrue();
        }
    }

    @Test
    void endsInInlineTagNameNotForOtherText() {
        // A closed tag, no name, a name that starts with a digit, a name that ends before the word does, no brace.
        for (var word : List.of("{@code}", "{@", "{@1", "{@code(x", "{@code}x", "@code", "{code", "code")) {
            var breaks = new MarkdownLineBreaks("/// a " + word + " b}");

            assertThat(breaks.endsInInlineTagName(("/// a " + word).length()))
                    .as(word)
                    .isFalse();
        }
        assertThat(new MarkdownLineBreaks("/// {@code a b").endsInInlineTagName("/// {@code a".length()))
                .isFalse();
        assertThat(new MarkdownLineBreaks("///").endsInInlineTagName(0)).isFalse();
    }

    @Test
    void skipWhitespaceFindsTheNextWordOrTheEndOfTheLine() {
        var breaks = new MarkdownLineBreaks("///   foo  ");

        assertThat(breaks.skipWhitespace("///".length())).isEqualTo("///   ".length());
        assertThat(breaks.skipWhitespace("///   ".length())).isEqualTo("///   ".length());
        assertThat(breaks.skipWhitespace("///   foo".length())).isEqualTo("///   foo  ".length());
    }

    @Test
    void wordEndFindsTheNextBlankOrTheEndOfTheLine() {
        var breaks = new MarkdownLineBreaks("/// foo bar");

        assertThat(breaks.wordEnd("/// ".length())).isEqualTo("/// foo".length());
        assertThat(breaks.wordEnd("/// foo".length())).isEqualTo("/// foo".length());
        assertThat(breaks.wordEnd("/// foo ".length())).isEqualTo("/// foo bar".length());
    }

    /** The numbers of the lines of {@code run}, a {@code ///} comment, that javadoc keeps as written, from 1. */
    private static List<Integer> verbatimLines(String run) {
        return MarkdownLineBreaks.verbatimLines(run.lines().toList()).stream()
                .mapToObj(i -> i + 1)
                .toList();
    }

    @Test
    void aFencedCodeBlockIsVerbatimFromFenceToFence() {
        assertThat(verbatimLines("""
            /// Text.
            /// ```java
            /// code
            ///
            /// code
            /// ```
            /// Text.
            """)).containsExactly(2, 3, 4, 5, 6);
        assertThat(verbatimLines("""
            /// ~~~
            /// code
            /// ~~~
            /// Text.
            """)).containsExactly(1, 2, 3);
    }

    @Test
    void aFenceIsClosedOnlyByAFenceOfItsCharacterThatIsAtLeastAsLong() {
        assertThat(verbatimLines("""
            /// ````
            /// ```
            /// ~~~~
            /// ```` not a fence: words after it
            /// `````
            /// Text.
            """)).containsExactly(1, 2, 3, 4, 5);
    }

    @Test
    void aFenceIndentedFourBlanksMoreThanTheOpeningOneIsCode() {
        // CommonMark allows a closing fence three blanks of indentation; this one is in a text block of the example.
        assertThat(verbatimLines("""
            /// ```java
            /// String markdown = \"""
            ///     ```
            ///     \""";
            /// code
            /// ```
            /// Text.
            """)).containsExactly(1, 2, 3, 4, 5, 6);
        assertThat(verbatimLines("""
            /// ```
            /// code
            ///    ```
            /// Text.
            """)).containsExactly(1, 2, 3);
        assertThat(verbatimLines("""
            /// > - ```
            /// >   code
            /// >       ```
            /// >   code
            /// >   ```
            /// > Text.
            """)).containsExactly(1, 2, 3, 4, 5);
    }

    @Test
    void theBlankAfterAQuoteMarkerIsNoIndentationOfTheClosingFence() {
        // CommonMark takes one blank after `>` for the marker, so this closing fence is indented by three.
        assertThat(verbatimLines("""
            /// >```
            /// > code
            /// >    ```
            /// > Text.
            """)).containsExactly(1, 2, 3);
    }

    @Test
    void anUnclosedFenceRunsToTheEndOfTheComment() {
        assertThat(verbatimLines("""
            /// Text.
            /// ```
            /// code
            /// code
            """)).containsExactly(2, 3, 4);
    }

    @Test
    void aBacktickFenceCannotHaveABacktickInItsInfoString() {
        assertThat(verbatimLines("""
            /// ```a ` b```
            /// Text.
            """)).isEmpty();
    }

    @Test
    void aFenceInAListItemOrABlockQuoteIsAFence() {
        assertThat(verbatimLines("""
            /// - Item:
            ///   ```
            ///   code
            ///   ```
            ///   - Nested item:
            ///     ```
            ///     code
            ///     ```
            /// - ```
            ///   code
            ///   ```
            /// Text.
            """)).containsExactly(2, 3, 4, 6, 7, 8, 9, 10, 11);
    }

    @Test
    void aFenceInABlockQuoteIsClosedByAFenceInTheBlockQuote() {
        assertThat(verbatimLines("""
            /// > ```
            /// ```
            /// > code
            /// > ```
            /// > Text.
            """)).containsExactly(1, 2, 3, 4);
        assertThat(verbatimLines("""
            /// ```
            /// > ```
            /// code
            /// ```
            /// Text.
            """)).containsExactly(1, 2, 3, 4);
        assertThat(verbatimLines("""
            /// > ```
            /// ````
            /// > code
            /// > ```
            /// > Text.
            """)).containsExactly(1, 2, 3, 4);
    }

    @Test
    void anIndentedLineAfterABlankLineIsCode() {
        // A blank line has nothing to wrap, so it does not count, but it does not end the code block either.
        assertThat(verbatimLines("""
            /// Text.
            ///
            ///     code
            ///
            ///     code
            ///   Text.
            """)).containsExactly(3, 5);
    }

    @Test
    void anIndentedLineAfterALineOfTextContinuesIt() {
        // An indented code block cannot interrupt a paragraph, also not in a list item or a block quote.
        assertThat(verbatimLines("""
            /// Text.
            ///     More text.
            /// - Item.
            ///       More text.
            /// > Quote.
            /// >     More text.
            """)).isEmpty();
    }

    @Test
    void anIndentedLineAfterALineThatEndsItsBlockIsCode() {
        assertThat(verbatimLines("""
            /// # Heading
            ///     code
            """)).containsExactly(2);
        assertThat(verbatimLines("""
            /// ---
            ///     code
            """)).containsExactly(2);
        assertThat(verbatimLines("""
            /// | a | b |
            ///     code
            """)).containsExactly(2);
        assertThat(verbatimLines("""
            /// ```
            /// ```
            ///     code
            """)).containsExactly(1, 2, 3);
        assertThat(verbatimLines("""
            /// <pre>x</pre>
            ///     code
            """)).containsExactly(1, 2);
    }

    @Test
    void anIndentedFirstLineIsCode() {
        assertThat(verbatimLines("""
            ///     code
            /// Text.
            """)).containsExactly(1);
    }

    @Test
    void theIndentationAllLinesShareDoesNotCount() {
        // Javadoc removes it first, as javac does when it reads the comment.
        assertThat(verbatimLines("""
            ///     Text.
            ///     Text.
            ///
            ///     Text.
            """)).isEmpty();
        assertThat(verbatimLines("""
            ///      Text.
            ///
            ///          code
            """)).containsExactly(3);
        assertThat(verbatimLines("""
            ///\tText.
            ///
            ///\t\t\tcode
            """)).containsExactly(3);
    }

    @Test
    void aTabIndentsToTheNextMultipleOfFourColumns() {
        assertThat(verbatimLines("""
            /// Text.
            ///
            ///  \tcode
            """)).containsExactly(3);
        assertThat(verbatimLines("""
            ///\tText.
            ///
            ///\t \tcode
            """)).containsExactly(3);
    }

    @Test
    void aLineWithMoreSlashesBelongsToTheComment() {
        // javac reads `////` as `///` followed by a slash, which lowers the shared indentation to nothing. The line
        // itself is kept as written: a wrap would continue it with four slashes, which javadoc shows as a slash.
        assertThat(verbatimLines("""
            /// Text.
            ////
            ///
            ///    code
            """)).containsExactly(2, 4);
    }

    @Test
    void anIndentedLineInABlockQuoteIsCodeAfterABlankLineOfTheQuote() {
        assertThat(verbatimLines("""
            /// > Quote.
            /// >
            /// >     code
            /// > Quote.
            """)).containsExactly(3);
    }

    @Test
    void aLineInMoreBlockQuotesThanTheParagraphOpensAQuote() {
        // A paragraph cannot continue into a block quote that starts after it, so the indented line there is code.
        assertThat(verbatimLines("""
            /// The client is built like this:
            /// >     code
            """)).containsExactly(2);
        assertThat(verbatimLines("""
            /// > Text.
            /// > >     code
            /// > > > Text.
            /// > > >     More text.
            """)).containsExactly(2);
    }

    @Test
    void aLineInABlockQuoteAfterABlockTagOpensAQuote() {
        assertThat(verbatimLines("""
            /// @param x text
            /// >     code
            """)).containsExactly(2);
    }

    @Test
    void aLineThatIsATagInANewBlockQuoteStartsAnHtmlBlock() {
        // The tag does not continue the paragraph before the quote, so it starts an HTML block in it.
        assertThat(verbatimLines("""
            /// Text.
            /// > <span>
            /// > text
            """)).containsExactly(2, 3);
    }

    @Test
    void aLineInFewerBlockQuotesContinuesTheParagraph() {
        assertThat(verbatimLines("""
            /// > > Text.
            /// > More text.
            /// > >     More text.
            /// Lazy text.
            /// >     More text.
            """)).isEmpty();
    }

    @Test
    void aListItemWhoseTextStartsFiveBlanksAfterItsMarkerStartsWithCode() {
        assertThat(verbatimLines("""
            /// -     code
            /// 1.     code
            /// - text
            """)).containsExactly(1, 2);
    }

    @Test
    void theRowsOfATableAreVerbatim() {
        // A wrapped row would make a row of its own. The table goes on up to a blank line or another block, and an
        // indented line right after a row is code.
        assertThat(verbatimLines("""
            /// Name | Value
            /// --- | ---
            /// a | 1
            /// b
            ///     code
            ///
            /// Text.
            """)).containsExactly(1, 2, 3, 4, 5);
        assertThat(verbatimLines("""
            /// Text.
            ///
            /// | a | b |
            /// |:--|--:|
            /// row without pipes
            /// # Heading
            /// Text.
            /// > a | b
            /// > --- | ---
            /// > c | d
            """)).containsExactly(3, 4, 5, 8, 9, 10);
    }

    @Test
    void aTableCannotInterruptAParagraph() {
        // Javadoc reads these lines as text.
        assertThat(verbatimLines("""
            /// Text.
            /// a | b
            /// --- | ---
            /// c | d
            ///     More text.
            """)).isEmpty();
    }

    @Test
    void aTableNeedsAPipeAndAsManyCellsInItsDelimiterRow() {
        // Javadoc reads each of these as text or as a heading. A leading or trailing pipe is no cell.
        for (var run : List.of(
                "/// a | b | c\n/// --- | ---",
                "/// a \\| b\n/// --- | ---",
                "/// Title\n/// ---|",
                "/// a |\n/// ---")) {
            assertThat(verbatimLines(run)).as(run).isEmpty();
        }
        for (var run : List.of("/// | a | b\n/// --- | ---", "/// a | b |\n/// --- | ---")) {
            assertThat(verbatimLines(run)).as(run).containsExactly(1, 2);
        }
    }

    @Test
    void aThematicBreakEndsATable() {
        assertThat(verbatimLines("""
            /// a | b
            /// --- | ---
            /// 1 | 2
            /// ***
            /// Text.
            """)).containsExactly(1, 2, 3);
    }

    @Test
    void aPreBlockIsVerbatimUpToTheLineOfItsEndTag() {
        assertThat(verbatimLines("""
            /// Text.
            /// <pre>
            /// code
            /// code</pre> text
            /// Text.
            """)).containsExactly(2, 3, 4);
        assertThat(verbatimLines("""
            /// <PRE class="x">
            /// code
            /// </PRE>
            /// <textarea>
            /// text
            /// </script>
            /// Text.
            """)).containsExactly(1, 2, 3, 4, 5, 6);
    }

    @Test
    void theTextOfAPreThatDoesNotStartItsLineIsVerbatim() {
        // Javadoc passes the tags through in a paragraph or an HTML block, and the browser shows the text as written.
        assertThat(verbatimLines("""
            /// <div class="example"><pre>
            /// code
            /// </pre></div>
            ///
            /// Example: <pre>
            /// code
            /// code</pre> text
            /// Text.
            /// Text <pre>x</pre> text.
            /// Text.
            /// Text <pre> </pre> text.
            """)).containsExactly(2, 6, 7, 9);
    }

    @Test
    void aPreInACodeSpanOrACodeBlockIsText() {
        assertThat(verbatimLines("""
            /// Use `<pre>` for this.
            /// Text.
            /// ```
            /// <pre>
            /// ```
            /// Text.
            """)).containsExactly(3, 4, 5);
    }

    @Test
    void aPreBlockThatEndsOnItsFirstLineLeavesTheNextLineAlone() {
        assertThat(verbatimLines("""
            /// <pre>code</pre>
            /// Text.
            """)).containsExactly(1);
    }

    @Test
    void aTagThatOnlyLooksLikePreStartsNoBlock() {
        assertThat(verbatimLines("""
            /// <prefix>
            /// Text <presentation>
            /// Text.
            """)).isEmpty();
    }

    @Test
    void anHtmlBlockInABlockQuoteIsVerbatimUpToABlankLine() {
        // A continuation does not repeat the `>`, and an HTML block has no lazy continuation lines.
        assertThat(verbatimLines("""
            /// > <div>
            /// > text
            /// >
            /// > text
            """)).containsExactly(1, 2);
        assertThat(verbatimLines("""
            /// - > <p> text
            ///   > text
            ///
            /// text
            """)).containsExactly(1, 2);
    }

    @Test
    void anHtmlBlockInABlockQuoteEndsWithTheQuote() {
        assertThat(verbatimLines("""
            /// > <p> one
            /// > two
            /// three
            ///     four
            """)).containsExactly(1, 2);
    }

    @Test
    void anHtmlCommentInABlockQuoteIsVerbatimUpToItsEnd() {
        assertThat(verbatimLines("""
            /// > <!--
            /// > hidden
            /// >
            /// > hidden -->
            /// > text
            /// > <!-- hidden --> text
            /// > text
            """)).containsExactly(1, 2, 4, 6);
        assertThat(verbatimLines("""
            /// > <?php
            /// > ?>
            /// > <!DOCTYPE
            /// > html>
            /// > <![CDATA[
            /// > a > b
            /// > ]]>
            /// > text
            """)).containsExactly(1, 2, 3, 4, 5, 6, 7);
    }

    @Test
    void aLineWithTextAfterTheEndOfAnHtmlCommentIsVerbatim() {
        // The text belongs to the HTML block; on a line of its own it would start a paragraph, which the indented line
        // after it would continue.
        assertThat(verbatimLines("""
            /// <!-- note --> text
            ///     code
            /// <!--
            /// hidden --> text
            ///     code
            /// <!-- note -->
            /// text
            """)).containsExactly(1, 2, 4, 5);
    }

    @Test
    void aLineThatIsATagStartsAnHtmlBlockInABlockQuoteUnlessItContinuesAParagraph() {
        assertThat(verbatimLines("""
            /// > <span class="note" data-x='1' hidden>
            /// > text
            /// >
            /// > </span>
            /// > text
            """)).containsExactly(1, 2, 4, 5);
        assertThat(verbatimLines("""
            /// > text
            /// > <span>
            /// > text
            /// > <span> text
            """)).isEmpty();
    }

    @Test
    void anHtmlBlockOutsideABlockQuoteIsWrapped() {
        // There a continuation line stays in the HTML block, and in a list item it keeps the item's indentation.
        assertThat(verbatimLines("""
            /// <div>
            /// text
            /// - <div>
            ///   text
            """)).isEmpty();
    }

    @Test
    void anHtmlBlockInAListItemEndsWithTheItem() {
        // A line indented less than the text of the item ends the item, and the HTML block with it: the fence after it
        // is a fence.
        assertThat(verbatimLines("""
            /// - <p> text
            ///   text
            /// text
            /// ~~~
            /// code
            /// ~~~
            """)).containsExactly(4, 5, 6);
        assertThat(verbatimLines("""
            /// > - <p> text
            /// >   text
            /// > ```
            /// > code
            /// > ```
            """)).containsExactly(1, 2, 3, 4, 5);
        assertThat(verbatimLines("""
            /// > - <p> text
            /// > text
            /// > ```
            /// > code
            /// > ```
            """)).containsExactly(1, 3, 4, 5);
    }

    @Test
    void aBlankLineDoesNotEndAnHtmlCommentInAListItem() {
        // The comment goes on up to its end marker, and the indented line in it is HTML, not code.
        assertThat(verbatimLines("""
            /// - <!--
            ///
            ///       hidden
            ///   -->
            """)).isEmpty();
    }

    @Test
    void anIndentedLineInAnHtmlBlockIsHtml() {
        // So it is wrapped whether or not the line that starts the block is: a wrapped first line continues the block.
        assertThat(verbatimLines("""
            /// <div>
            ///     text
            ///
            ///     code
            """)).containsExactly(4);
        assertThat(verbatimLines("""
            /// <p> text
            /// text
            ///     text
            """)).isEmpty();
        assertThat(verbatimLines("""
            /// <!--
            ///
            ///     text -->
            ///     code
            """)).containsExactly(4);
    }

    @Test
    void aPreInAnHtmlBlockIsVerbatimUpToItsEndTag() {
        assertThat(verbatimLines("""
            /// <div>
            /// <pre>
            /// code
            /// </pre>
            /// text
            /// </div>
            """)).containsExactly(2, 3, 4);
    }

    @Test
    void aBlockTagStartsTheMarkdownOver() {
        // Javadoc reads the text of a block tag as Markdown of its own: the HTML block before it ends there.
        assertThat(verbatimLines("""
            /// <p>Converted from a classic doc comment.
            /// @param x for example:
            /// ```
            /// code
            /// ```
            """)).containsExactly(3, 4, 5);
        assertThat(verbatimLines("""
            /// Text.
            ///
            ///     code
            /// @return text
            ///     more text
            ///     @throws IllegalStateException more text
            """)).containsExactly(3);
    }

    @Test
    void aLineThatStartsWithAnAtInIndentedCodeIsCode() {
        assertThat(verbatimLines("""
            /// Text.
            ///
            ///     @Override
            ///     code
            """)).containsExactly(3, 4);
        assertThat(verbatimLines("""
            /// Text.
            ///
            ///     code
            ///     @Override
            """)).containsExactly(3, 4);
    }

    @Test
    void theBodyOfASnippetIsVerbatimUpToTheBraceThatClosesTheTag() {
        assertThat(verbatimLines("""
            /// Example: {@snippet lang=java :
            /// if (a) {
            ///     b();
            /// }
            /// } and text.
            /// Text.
            """)).containsExactly(2, 3, 4, 5);
    }

    @Test
    void aSnippetWithoutABodyLeavesTheNextLineAlone() {
        assertThat(verbatimLines("""
            /// {@snippet file="Example.java" region=a}
            /// {@snippet class=Example}
            /// Text.
            """)).isEmpty();
    }

    @Test
    void aSnippetHeaderOnTwoLinesKeepsTheSecondAsWritten() {
        assertThat(verbatimLines("""
            /// {@snippet lang=java
            /// :
            /// code
            /// }
            /// Text.
            """)).containsExactly(2, 3, 4);
    }

    @Test
    void aSnippetInCodeOrEscapedIsNoTag() {
        assertThat(verbatimLines("""
            /// Write `{@snippet :` and ``{@snippet`` in code spans, or \\{@snippet escaped.
            /// Text.
            /// ```
            /// {@snippet :
            /// ```
            /// Text.
            """)).containsExactly(3, 4, 5);
        assertThat(verbatimLines("""
            /// An unclosed ` backtick, then {@snippet :
            /// code
            /// }
            """)).containsExactly(2, 3);
    }

    @Test
    void aSnippetInAnIndentedCodeBlockIsNoTag() {
        assertThat(verbatimLines("""
            /// Text.
            ///
            ///     {@snippet :
            /// Text.
            """)).containsExactly(3);
    }

    @Test
    void aCodeSpanEndsOnlyAtARunOfAsManyBackticks() {
        // As in javadoc, the two backticks do not close the span of one, so the snippet after the one is a tag.
        assertThat(verbatimLines("""
            /// Text ` and {@snippet : ``
            /// code
            /// }
            """)).containsExactly(2, 3);
    }

    @Test
    void theTagNameOfASnippetEndsAtWhitespaceOrABrace() {
        assertThat(verbatimLines("""
            /// {@snippets :
            /// Text.
            """)).isEmpty();
        assertThat(verbatimLines("""
            /// Text {@snippet}
            ///     code
            """)).containsExactly(2);
        assertThat(verbatimLines("""
            /// {@snippet
            /// code}
            /// Text.
            """)).containsExactly(2);
    }

    @Test
    void aSnippetBodyHidesTheBlocksInIt() {
        // Javadoc takes the body out of the Markdown: a fence in it opens no code block.
        assertThat(verbatimLines("""
            /// {@snippet :
            /// ```
            /// }
            /// Text.
            ///     More text.
            """)).containsExactly(2, 3);
    }

    @Test
    void aSnippetEndsTheParagraph() {
        // Javadoc shows a snippet as a block of its own, with or without a body, so an indented line after it is code.
        assertThat(verbatimLines("""
            /// Text {@snippet :
            /// x
            /// } and text
            ///     code
            """)).containsExactly(2, 3, 4);
        assertThat(verbatimLines("""
            /// Text {@snippet file="Example.java"}
            ///     code
            """)).containsExactly(2);
        assertThat(verbatimLines("""
            /// Text {@snippet :
            /// x
            /// }
            /// Text.
            ///     More text.
            """)).containsExactly(2, 3);
    }

    @Test
    void aLineWithTextAfterASnippetIsVerbatim() {
        // Javadoc shows that text after the snippet, not as a paragraph. Wrapped onto a line of its own, it would start
        // one, which the next line would continue.
        assertThat(verbatimLines("""
            /// Text {@snippet file="Example.java"} and text
            /// Text {@snippet file="Example.java"}
            /// Text {@snippet file="Example.java"} text {@snippet file="Other.java"}
            /// {@snippet :
            /// }
            """)).containsExactly(1, 3, 5);
    }

    @Test
    void aContinuationKeepsTheIndentationOfItsLine() {
        assertThat(MarkdownLineBreaks.continuation("///     a b", "///     a".length()))
                .isEqualTo("///     b");
        assertThat(MarkdownLineBreaks.continuation("/// a  \tb", "/// a".length()))
                .isEqualTo("/// b");
        assertThat(MarkdownLineBreaks.continuation("///\ta b", "///\ta".length()))
                .isEqualTo("///\tb");
        // A no-break space is not where the line breaks, and it stays.
        assertThat(MarkdownLineBreaks.continuation("/// a  b", "/// a".length()))
                .isEqualTo("///  b");
    }
}
