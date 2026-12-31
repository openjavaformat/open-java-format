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

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

final class LineCommentTest {

    @Test
    void wrappingKeepsThePrefixAndAddsTheMissingSpaceOnlyOnce() {
        var lines = new ArrayList<String>();
        new LineComment("///one two three four five").withMissingSpace().wrapAsWritten(lines, 9);
        assertThat(lines).containsExactly("/// one", "/// two", "/// three", "/// four", "/// five");
    }

    @Test
    void normalizedReplacesEachTabWithBlanksUpToTheNextFourthColumn() {
        assertThat(new LineComment("//\tfoo").normalized().text()).isEqualTo("//  foo");
        assertThat(new LineComment("//\t\tfoo").normalized().text()).isEqualTo("//      foo");
        assertThat(new LineComment("// \tfoo").normalized().text()).isEqualTo("//  foo");
        assertThat(new LineComment("// a\tb").normalized().text()).isEqualTo("// a    b");
        assertThat(new LineComment("// ab\tc").normalized().text()).isEqualTo("// ab   c");
        assertThat(new LineComment("////\tfoo").normalized().text()).isEqualTo("////    foo");
        // The missing space comes last: before the tabs, it would move `c` to the next multiple of four, but not `b`.
        assertThat(new LineComment("//byte\tb").normalized().text()).isEqualTo("// byte  b");
        assertThat(new LineComment("//short\tc").normalized().text()).isEqualTo("// short c");
        assertThat(new LineComment("//foo").normalized().text()).isEqualTo("// foo");
        assertThat(new LineComment("// foo").normalized().text()).isEqualTo("// foo");
        // Javadoc reads the tabs of a Markdown line.
        assertThat(new LineComment("///\tfoo\tbar").normalized().text()).isEqualTo("///\tfoo\tbar");
    }

    @Test
    void aLineOfThreeSlashesIsAShellCommandWithAPathToEnvThatPassesOnTheArguments() {
        // JBang runs the script, or the java launcher does (JEP 330).
        assertThat(new LineComment("///usr/bin/env jbang \"$0\" \"$@\" ; exit $?").isShellCommand())
                .isTrue();
        assertThat(new LineComment("///usr/bin/env java --source 21 \"$0\" \"$@\" ; exit $?").isShellCommand())
                .isTrue();
        assertThat(new LineComment("///usr/bin/env bash -c 'exec jbang \"$0\" \"$@\"' \"$0\" \"$@\"; exit $?")
                        .isShellCommand())
                .isTrue();
        assertThat(new LineComment("////usr/bin/env jbang $0 $@").isShellCommand())
                .isTrue();
        // Without `$@`, without `$0`, or without a path to env for its first word, it is Markdown.
        assertThat(new LineComment("///usr/bin/env java --source 21 \"$0\"").isShellCommand())
                .isFalse();
        assertThat(new LineComment("///usr/bin/env jbang \"$@\"").isShellCommand())
                .isFalse();
        assertThat(new LineComment("///usr/bin/jbang \"$0\" \"$@\"").isShellCommand())
                .isFalse();
        assertThat(new LineComment("///env java \"$0\" \"$@\"").isShellCommand())
                .isFalse();
        assertThat(new LineComment("///I/O helpers.").isShellCommand()).isFalse();
        // A `//` line needs only a path for its first word, as before.
        assertThat(new LineComment("//usr/bin/env jbang \"$0\" \"$@\" ; exit $?").isShellCommand())
                .isTrue();
    }

    @Test
    void firstIsTheBlankAfterTheFirstWord() {
        assertThat(new LineComment("// foo bar").firstBreak()).isEqualTo("// foo".length());
        assertThat(new LineComment("/// a b").firstBreak()).isEqualTo("/// a".length());
        // The blanks before the word are its indentation, no place to wrap the line.
        assertThat(new LineComment("//foo bar").firstBreak()).isEqualTo("//foo".length());
        assertThat(new LineComment("//     foo bar").firstBreak()).isEqualTo("//     foo".length());
        assertThat(new LineComment("////   foo bar").firstBreak()).isEqualTo("////   foo".length());
    }

    @Test
    void firstIsTheLengthOfALineThatCannotBeWrapped() {
        for (var line :
                List.of("//", "// foo", "//     foo", "///", "/// foo", "/// # Heading text", "/// | a | b |")) {
            assertThat(new LineComment(line).firstBreak()).as(line).isEqualTo(line.length());
        }
    }

    @Test
    void firstSkipsANoBreakSpace() {
        assertThat(new LineComment("// foo bar baz").firstBreak()).isEqualTo("// foo bar".length());
    }

    @Test
    void firstOfAMarkdownLineKeepsTheBlockMarkersAndTheWordAfterThem() {
        assertThat(new LineComment("/// - foo bar").firstBreak()).isEqualTo("/// - foo".length());
        assertThat(new LineComment("/// > 1. foo bar").firstBreak()).isEqualTo("/// > 1. foo".length());
        assertThat(new LineComment("/// foo - bar baz").firstBreak()).isEqualTo("/// foo -".length());
    }

    @Test
    void firstOfALineWithOtherSlashesIgnoresBlockMarkers() {
        assertThat(new LineComment("// - foo bar").firstBreak()).isEqualTo("// -".length());
        assertThat(new LineComment("//// - foo bar").firstBreak()).isEqualTo("//// -".length());
    }

    @Test
    void lastIsTheLastBlankUpToTheLimit() {
        var comment = new LineComment("// foo bar baz");

        assertThat(comment.lastBreak("// foo bar baz".length() - 1)).isEqualTo("// foo bar".length());
        assertThat(comment.lastBreak("// foo bar".length())).isEqualTo("// foo bar".length());
        assertThat(comment.lastBreak("// foo bar".length() - 1)).isEqualTo("// foo".length());
    }

    @Test
    void lastIsMinusOneWithoutABlankAfterTheFirstWord() {
        var comment = new LineComment("// foo bar");

        assertThat(comment.lastBreak("// foo".length() - 1)).isEqualTo(-1);
        // Not at the blank after the slashes either, which would leave the line empty.
        assertThat(comment.lastBreak("//".length())).isEqualTo(-1);
        assertThat(new LineComment("//     foo bar").lastBreak("//     foo".length() - 1))
                .isEqualTo(-1);
    }

    @Test
    void lastOfAMarkdownLineIsNotBeforeAWordThatStartsABlock() {
        var line = "/// foo - bar";
        var comment = new LineComment(line);

        assertThat(comment.lastBreak(line.length() - 1)).isEqualTo("/// foo -".length());
        assertThat(comment.lastBreak("/// foo -".length() - 1)).isEqualTo(-1);
        assertThat(new LineComment("//// foo - bar").lastBreak("//// foo -".length() - 1))
                .isEqualTo("//// foo".length());
    }

    @Test
    void lastOfAMarkdownLineThatIsNeverWrappedIsMinusOne() {
        var line = "/// # Heading text";

        assertThat(new LineComment(line).lastBreak(line.length() - 1)).isEqualTo(-1);
    }

    @Test
    void mayBreakAtABreakingBlankOnly() {
        var line = "// foo bar baz";
        var comment = new LineComment(line);

        assertThat(comment.mayBreakAt(line.indexOf(' ', 3))).isTrue();
        assertThat(comment.mayBreakAt(line.indexOf(' '))).isFalse();
        assertThat(comment.mayBreakAt(line.indexOf('b'))).isFalse();
    }

    @Test
    void mayBreakAtFollowsTheMarkdownRulesOnAMarkdownLineOnly() {
        for (var next : List.of("- b", "@return b", "# b")) {
            assertThat(new LineComment("/// a " + next).mayBreakAt("/// a".length()))
                    .as(next)
                    .isFalse();
            assertThat(new LineComment("// a " + next).mayBreakAt("// a".length()))
                    .as(next)
                    .isTrue();
        }
    }
}
