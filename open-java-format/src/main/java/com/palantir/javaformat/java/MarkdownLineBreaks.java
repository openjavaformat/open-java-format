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

import static java.util.regex.Pattern.CASE_INSENSITIVE;
import static java.util.regex.Pattern.COMMENTS;

import com.google.common.base.CharMatcher;
import java.util.regex.Pattern;

/**
 * Where a line of a {@code ///} doc comment can be wrapped without changing what javadoc makes of it. Javadoc reads
 * such a comment as CommonMark (JEP 467), so a word that can start a block, such as {@code -}, {@code >}, {@code #},
 * {@code 1.} or {@code <div>}, turns the continuation line into a list, a block quote, a heading or an HTML block
 * when a wrap puts it first on that line. A word that starts with {@code @} turns it into a block tag, as in a
 * classic doc comment.
 *
 * <p>The rules look at one line at a time: before JDK 23 javac hands every {@code ///} line over as a comment of its
 * own, so nothing else of the comment is known. Where a word may or may not start a block, it is taken to start one:
 * the line then breaks before an earlier word, or stays long if there is none. The words follow google-java-format's,
 * see <a href="https://github.com/google/google-java-format/pull/1543">google-java-format#1543</a>, with two
 * differences. Any ordered list number counts, not only 1: inside a list item, {@code 2.} starts the next item. And no
 * word that starts with a pipe goes first on a line: javadoc reads such a line as text unless a delimiter row follows,
 * but {@link #mayWrap} takes it for a table row and leaves it long.
 *
 * <p>A wrapped line keeps its indentation, see {@link #continuation}.
 */
final class MarkdownLineBreaks {

    /** The slashes of a Markdown doc comment line; four or more make an ordinary line comment. */
    static final String PREFIX = "///";

    /** The markers of the block quotes and list items that a line starts with, and the whitespace around them. */
    private static final Pattern CONTAINER_MARKERS = Pattern.compile("\\s*(?:(?:>|[-+*]\\s|\\d{1,9}[.)]\\s)\\s*)*");

    /**
     * A block that ends where its line ends, so that a wrap moves the rest of the line out of it: an ATX heading, a
     * table row (in the usual style, starting with a pipe) and a code fence, whose info string would become the first
     * line of code.
     */
    private static final Pattern SINGLE_LINE_BLOCK = Pattern.compile("#{1,6}(?:\\s|$)|```|~~~|\\|");

    /**
     * A word made of what a table delimiter row is made of: a bullet list item ({@code -}), a setext heading
     * underline ({@code --}), a thematic break ({@code ---}) or a cell of a delimiter row ({@code |-|}, {@code :--}).
     */
    private static final Pattern TABLE_DELIMITER = Pattern.compile("[:|-]*-[:|-]*");

    /** The other words that start a block when they are the first on a line. */
    private static final Pattern BLOCK_MARKER = Pattern.compile("""
        \\*+ | _+ | =+   # a bullet list item, a thematic break, a setext heading underline
        | \\#{1,6}       # an ATX heading
        | \\d{1,9}[.)]   # an ordered list item
        | `{3,}[^`]*     # a code fence, which cannot have a backtick in its info string
        """, COMMENTS);

    /** The start of an HTML block of type 1, such as {@code <pre>}, which keeps its text as written. */
    private static final String RAW_HTML_BLOCK_START = "<(?:script|pre|style|textarea)(?:>|$)";

    private static final Pattern RAW_HTML_BLOCK = Pattern.compile(RAW_HTML_BLOCK_START, CASE_INSENSITIVE);

    /** The start of an HTML block of the types 1 to 6, which, unlike type 7, can interrupt a paragraph. */
    private static final Pattern HTML_BLOCK_START =
            Pattern.compile(RAW_HTML_BLOCK_START + """
                | <!-- | <\\? | <![a-z] | <!\\[CDATA\\[
                | </?(?:address|article|aside|base|basefont|blockquote|body|caption|center|col|colgroup
                  |dd|details|dialog|dir|div|dl|dt|fieldset|figcaption|figure|footer|form|frame|frameset
                  |h1|h2|h3|h4|h5|h6|head|header|hr|html|iframe|legend|li|link|main|menu|menuitem|nav|noframes
                  |ol|optgroup|option|p|param|search|section|summary
                  |table|tbody|td|tfoot|th|thead|title|tr|track|ul)(?:/?>|$)
                """, CASE_INSENSITIVE | COMMENTS);

    private MarkdownLineBreaks() {}

    /**
     * The line that continues {@code line}, a {@code ///} line, when it is wrapped at the whitespace at {@code index}:
     * the slashes and the indentation of {@code line}, then the words after the break. Javadoc removes only the
     * indentation that all lines of the comment share, so a continuation with a single blank after its slashes would
     * lower it for the whole comment, and the other lines could become code.
     */
    static String continuation(String line, int index) {
        var indentation = CharMatcher.whitespace().negate().indexIn(line, PREFIX.length());
        return line.substring(0, indentation) + CharMatcher.breakingWhitespace().trimLeadingFrom(line.substring(index));
    }

    /**
     * Whether {@code content}, the text of a {@code ///} line after its slashes, can be wrapped at all. A heading, a
     * table row or a code fence is left as long as it is, and so is a line that starts an HTML block in a list item or
     * a block quote: an HTML block has no lazy continuation lines, so the wrapped words would leave the container.
     * Nor is the line of a {@code <pre>} wrapped, whose text is kept as written. The lines after it, like those of a
     * code block, cannot be told from text one line at a time.
     */
    static boolean mayWrap(String content) {
        var containers = CONTAINER_MARKERS.matcher(content);
        containers.lookingAt();
        var start = containers.end();
        if (SINGLE_LINE_BLOCK.matcher(content).region(start, content.length()).lookingAt()) {
            return false;
        }
        var word = content.substring(start, wordEnd(content, start));
        var inContainer = !containers.group().isBlank();
        return !RAW_HTML_BLOCK.matcher(word).lookingAt()
                && !(inContainer && HTML_BLOCK_START.matcher(word).lookingAt());
    }

    /**
     * The index of the first word of {@code line} from {@code from} on that would not start a block if a wrap left it
     * the last word on its line, or the length of the line if there is none. Wrapped right after its {@code -}, a list
     * item becomes an empty one followed by a paragraph, and a line wrapped right after a leading {@code ***} becomes a
     * thematic break.
     */
    static int contentStart(String line, int from) {
        var start = skipWhitespace(line, from);
        while (start < line.length() && startsBlock(line, start)) {
            start = skipWhitespace(line, wordEnd(line, start));
        }
        return start;
    }

    /**
     * Whether {@code line} can be wrapped at the whitespace at {@code index}: the continuation line does not start
     * with a word that starts a block or a block tag, and the line does not end in a backslash, which makes a hard line
     * break of the wrap.
     */
    static boolean mayBreakAt(String line, int index) {
        var next = skipWhitespace(line, index);
        return !startsBlock(line, next) && !line.startsWith("@", next) && !endsInBackslash(line, index);
    }

    /** Whether the word at {@code start} would start a block as the first word of a line. */
    private static boolean startsBlock(String line, int start) {
        if (start >= line.length()) {
            return false;
        }
        var word = line.substring(start, wordEnd(line, start));
        return switch (word.charAt(0)) {
            // A block quote needs no blank after its `>`, and a line that starts with a pipe is taken for a table row.
            case '>', '|' -> true;
            case '+' -> word.equals("+");
            case '~' -> word.startsWith("~~~");
            case '<' -> HTML_BLOCK_START.matcher(word).lookingAt();
            case '-', ':' -> TABLE_DELIMITER.matcher(word).matches();
            default -> BLOCK_MARKER.matcher(word).matches();
        };
    }

    private static boolean endsInBackslash(String line, int end) {
        var last = end - 1;
        while (last >= 0 && CharMatcher.whitespace().matches(line.charAt(last))) {
            last--;
        }
        return last >= 0 && line.charAt(last) == '\\';
    }

    private static int skipWhitespace(String line, int from) {
        var index = CharMatcher.whitespace().negate().indexIn(line, from);
        return index < 0 ? line.length() : index;
    }

    private static int wordEnd(String line, int start) {
        var index = CharMatcher.whitespace().indexIn(line, start);
        return index < 0 ? line.length() : index;
    }
}
