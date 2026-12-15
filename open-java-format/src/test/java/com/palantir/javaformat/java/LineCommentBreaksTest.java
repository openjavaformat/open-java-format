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

import com.palantir.javaformat.java.JavaCommentsHelper.LineCommentBreaks;
import java.util.List;
import org.junit.jupiter.api.Test;

final class LineCommentBreaksTest {

    @Test
    void firstIsTheBlankAfterTheFirstWord() {
        assertThat(new LineCommentBreaks("// foo bar").first()).isEqualTo("// foo".length());
        assertThat(new LineCommentBreaks("/// a b").first()).isEqualTo("/// a".length());
    }

    @Test
    void firstIsTheLengthOfALineThatCannotBeWrapped() {
        for (var line : List.of("//", "// foo", "///", "/// foo", "/// # Heading text", "/// | a | b |")) {
            assertThat(new LineCommentBreaks(line).first()).as(line).isEqualTo(line.length());
        }
    }

    @Test
    void firstSkipsANoBreakSpace() {
        assertThat(new LineCommentBreaks("// foo bar baz").first()).isEqualTo("// foo bar".length());
    }

    @Test
    void firstOfAMarkdownLineKeepsTheBlockMarkersAndTheWordAfterThem() {
        assertThat(new LineCommentBreaks("/// - foo bar").first()).isEqualTo("/// - foo".length());
        assertThat(new LineCommentBreaks("/// > 1. foo bar").first()).isEqualTo("/// > 1. foo".length());
        assertThat(new LineCommentBreaks("/// foo - bar baz").first()).isEqualTo("/// foo -".length());
    }

    @Test
    void firstOfALineWithOtherSlashesIgnoresBlockMarkers() {
        assertThat(new LineCommentBreaks("// - foo bar").first()).isEqualTo("// -".length());
        assertThat(new LineCommentBreaks("//// - foo bar").first()).isEqualTo("//// -".length());
    }

    @Test
    void lastIsTheLastBlankUpToTheLimit() {
        var breaks = new LineCommentBreaks("// foo bar baz");

        assertThat(breaks.last("// foo bar baz".length() - 1)).isEqualTo("// foo bar".length());
        assertThat(breaks.last("// foo bar".length())).isEqualTo("// foo bar".length());
        assertThat(breaks.last("// foo bar".length() - 1)).isEqualTo("// foo".length());
    }

    @Test
    void lastIsMinusOneWithoutABlankAfterTheFirstWord() {
        var breaks = new LineCommentBreaks("// foo bar");

        assertThat(breaks.last("// foo".length() - 1)).isEqualTo(-1);
        // Not at the blank after the slashes either, which would leave the line empty.
        assertThat(breaks.last("//".length())).isEqualTo(-1);
    }

    @Test
    void lastOfAMarkdownLineIsNotBeforeAWordThatStartsABlock() {
        var line = "/// foo - bar";
        var breaks = new LineCommentBreaks(line);

        assertThat(breaks.last(line.length() - 1)).isEqualTo("/// foo -".length());
        assertThat(breaks.last("/// foo -".length() - 1)).isEqualTo(-1);
        assertThat(new LineCommentBreaks("//// foo - bar").last("//// foo -".length() - 1))
                .isEqualTo("//// foo".length());
    }

    @Test
    void lastOfAMarkdownLineThatIsNeverWrappedIsMinusOne() {
        var line = "/// # Heading text";

        assertThat(new LineCommentBreaks(line).last(line.length() - 1)).isEqualTo(-1);
    }

    @Test
    void mayBreakAtABreakingBlankOnly() {
        var line = "// foo bar baz";
        var breaks = new LineCommentBreaks(line);

        assertThat(breaks.mayBreakAt(line.indexOf(' ', 3))).isTrue();
        assertThat(breaks.mayBreakAt(line.indexOf(' '))).isFalse();
        assertThat(breaks.mayBreakAt(line.indexOf('b'))).isFalse();
    }

    @Test
    void mayBreakAtFollowsTheMarkdownRulesOnAMarkdownLineOnly() {
        for (var next : List.of("- b", "@return b", "# b")) {
            assertThat(new LineCommentBreaks("/// a " + next).mayBreakAt("/// a".length()))
                    .as(next)
                    .isFalse();
            assertThat(new LineCommentBreaks("// a " + next).mayBreakAt("// a".length()))
                    .as(next)
                    .isTrue();
        }
    }
}
