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
}
