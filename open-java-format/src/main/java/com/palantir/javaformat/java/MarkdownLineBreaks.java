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
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Where a line of a {@code ///} doc comment can be wrapped without changing what javadoc makes of it. Javadoc reads
 * such a comment as CommonMark (JEP 467), so a word that can start a block, such as {@code -}, {@code >}, {@code #},
 * {@code 1.} or {@code <div>}, turns the continuation line into a list, a block quote, a heading or an HTML block
 * when a wrap puts it first on that line. A word that starts with {@code @} turns it into a block tag, as in a
 * classic doc comment. And the name of an inline tag stays on the line of its content: in {@code {@code value}},
 * javadoc keeps a line break after the name in the rendered code.
 *
 * <p>Most rules look at one line at a time. Where a word may or may not start a block, it is taken to start one: the
 * line then breaks before an earlier word, or stays long if there is none. The words follow google-java-format's, see
 * <a href="https://github.com/google/google-java-format/pull/1543">google-java-format#1543</a>, with two differences.
 * Any ordered list number counts, not only 1: inside a list item, {@code 2.} starts the next item. And no word that
 * starts with a pipe goes first on a line: javadoc reads such a line as text unless a delimiter row follows, but
 * {@link #mayWrap} takes it for a table row and leaves it long.
 *
 * <p>Whether a line is code, though, depends on the lines before it, and so does how much of its indentation javadoc
 * removes: {@link #verbatimLines} reads the whole run of {@code ///} lines for that, and {@link #continuation} keeps a
 * wrapped line's indentation.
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

    /** The end tag that ends an HTML block of type 1, whichever of the four tags started it. */
    private static final Pattern RAW_HTML_BLOCK_END =
            Pattern.compile("</(?:script|pre|style|textarea)>", CASE_INSENSITIVE);

    /** The indentation that makes a line code, unless it continues a paragraph. */
    private static final int CODE_INDENT = 4;

    /** The block quote markers a line starts with, each with up to three blanks before it and one after it. */
    private static final Pattern QUOTE_MARKERS = Pattern.compile("(?: {0,3}> ?)*");

    /** A list item whose text starts five blanks or more after its marker, which makes the text code. */
    private static final Pattern LIST_ITEM_STARTING_WITH_CODE = Pattern.compile(" {0,3}(?:[-+*]|\\d{1,9}[.)]) {5,}\\S");

    /** A code fence, as javadoc reads it: a backtick fence cannot have a backtick in its info string. */
    private static final Pattern CODE_FENCE = Pattern.compile("(`{3,})[^`]*|(~{3,}).*");

    /**
     * A line that is just an open or a closing tag, which starts an HTML block of type 7 where it does not continue a
     * paragraph.
     */
    private static final Pattern HTML_TAG_LINE = Pattern.compile("""
        (?: < [A-Za-z][A-Za-z0-9-]*
            (?: \\s+ [A-Za-z_:][A-Za-z0-9_.:-]* (?: \\s*=\\s* (?: [^\\s"'=<>`]+ | '[^']*' | "[^"]*" ) )? )*
            \\s* /?>
          | </ [A-Za-z][A-Za-z0-9-]* \\s* > )
        \\s*\
        """, COMMENTS);

    /** A thematic break, a setext heading underline or a lone list marker, which end with their line. */
    private static final Pattern RULE = Pattern.compile("[-_*=][-_*= ]*");

    private static final String SNIPPET_TAG = "{@snippet";

    /** The delimiter row under the header row of a table: cells of hyphens, with colons for the alignment. */
    private static final Pattern TABLE_DELIMITER_ROW =
            Pattern.compile("\\|?\\s*:?-+:?\\s*(?:\\|\\s*:?-+:?\\s*)*\\|?\\s*");

    /** An open or an end tag of the four elements whose text the browser shows as written, such as {@code <pre>}. */
    private static final Pattern RAW_TAG =
            Pattern.compile("<(/?)(?:script|pre|style|textarea)(?=[\\s/>]|$)[^>]*>?", CASE_INSENSITIVE);

    /** An ATX heading, which ends a table. */
    private static final Pattern ATX_HEADING = Pattern.compile("#{1,6}(?:\\s|$)");

    /** A block tag, such as {@code @param}, which javadoc reads where a line starts with it. */
    private static final Pattern BLOCK_TAG = Pattern.compile("\\s*@[A-Za-z]");

    /**
     * The name of an inline tag at the end of a word, with the brace and the at sign before it, as javac reads tag
     * names: {@code {@code value}} ends it at the blank. The tag's content starts right after it.
     */
    private static final Pattern INLINE_TAG_NAME =
            Pattern.compile("\\{@\\p{javaUnicodeIdentifierStart}[\\p{javaUnicodeIdentifierPart}.:-]*$");

    /** The {@code ///} line, slashes included. */
    private final String line;

    MarkdownLineBreaks(String line) {
        this.line = line;
    }

    /**
     * Whether the line can be wrapped at all. A heading, a table row or a code fence is left as long as it is, and so
     * is a line that starts an HTML block in a list item or a block quote: an HTML block has no lazy continuation
     * lines, so the wrapped words would leave the container. Nor is the line of a {@code <pre>} wrapped, whose text is
     * kept as written. The lines after it, like those of a code block, cannot be told from text one line at a time:
     * see {@link #verbatimLines}.
     */
    boolean mayWrap() {
        var containers = CONTAINER_MARKERS.matcher(line).region(PREFIX.length(), line.length());
        containers.lookingAt();
        var start = containers.end();
        if (SINGLE_LINE_BLOCK.matcher(line).region(start, line.length()).lookingAt()) {
            return false;
        }
        var word = line.substring(start, wordEnd(start));
        var inContainer = !containers.group().isBlank();
        return !RAW_HTML_BLOCK.matcher(word).lookingAt()
                && !(inContainer && HTML_BLOCK_START.matcher(word).lookingAt());
    }

    /**
     * The index of the first word after the slashes that would not start a block if a wrap left it the last word on
     * its line, or the length of the line if there is none. Wrapped right after its {@code -}, a list item becomes an
     * empty one followed by a paragraph, and a line wrapped right after a leading {@code ***} becomes a thematic break.
     */
    int contentStart() {
        var start = skipWhitespace(PREFIX.length());
        while (start < line.length() && startsBlock(start)) {
            start = skipWhitespace(wordEnd(start));
        }
        return start;
    }

    /**
     * Whether the line can be wrapped at the whitespace at {@code index}: the continuation line does not start with a
     * word that starts a block or a block tag, the line does not end in a backslash, which makes a hard line break of
     * the wrap, nor in the name of an inline tag, and the break is not inside a code span. Javadoc drops a space
     * between the name and the content of {@code {@code ...}} or {@code {@literal ...}}, but keeps a line break, which
     * shows as a leading space in the rendered code. Other inline tags drop either, and their names stay with their
     * content too, as in a classic doc comment.
     */
    boolean mayBreakAt(int index) {
        var next = skipWhitespace(index);
        return !startsBlock(next)
                && !line.startsWith("@", next)
                && !endsInBackslash(index)
                && !endsInInlineTagName(index)
                && !inCodeSpan(index);
    }

    /**
     * Whether {@code index} is inside a code span of {@code line}, paired on the line as {@link #verbatimLines} pairs
     * them. A line break in a code span reads as a blank, but split over two lines, a code span could pair differently
     * on the next run, and a {@code {@snippet}} after it could become a tag or stop being one.
     */
    private boolean inCodeSpan(int index) {
        var i = 0;
        while (i < index) {
            var c = line.charAt(i);
            if (c == '\\') {
                i += 2;
            } else if (c == '`') {
                var end = codeSpanEnd(line, i);
                // A run that pairs with none ends at its last backtick, before index, which is whitespace.
                if (end > index) {
                    return true;
                }
                i = end;
            } else {
                i++;
            }
        }
        return false;
    }

    /** Whether the word at {@code start} would start a block as the first word of a line. */
    boolean startsBlock(int start) {
        if (start >= line.length()) {
            return false;
        }
        var word = line.substring(start, wordEnd(start));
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

    /** Whether the last word before {@code index} ends in a backslash. */
    boolean endsInBackslash(int index) {
        var end = previousWordEnd(index);
        return end > 0 && line.charAt(end - 1) == '\\';
    }

    /** Whether the last word before {@code index} ends in the name of an inline tag. */
    boolean endsInInlineTagName(int index) {
        var end = previousWordEnd(index);
        var start = end;
        while (start > 0 && !CharMatcher.whitespace().matches(line.charAt(start - 1))) {
            start--;
        }
        return INLINE_TAG_NAME.matcher(line).region(start, end).find();
    }

    /** The end of the last word before {@code index}, or 0 if there is none. */
    private int previousWordEnd(int index) {
        var end = index;
        while (end > 0 && CharMatcher.whitespace().matches(line.charAt(end - 1))) {
            end--;
        }
        return end;
    }

    int skipWhitespace(int from) {
        return skipWhitespace(line, from);
    }

    int wordEnd(int start) {
        return wordEnd(line, start);
    }

    private static int skipWhitespace(String text, int from) {
        var index = CharMatcher.whitespace().negate().indexIn(text, from);
        return index < 0 ? text.length() : index;
    }

    private static int wordEnd(String text, int start) {
        var index = CharMatcher.whitespace().indexIn(text, start);
        return index < 0 ? text.length() : index;
    }

    /**
     * The end of the code span that starts at {@code start}: right after the next run of as many backticks on the
     * line. Without one, the backticks are text.
     */
    static int codeSpanEnd(String line, int start) {
        var end = runEnd(line, start);
        var length = end - start;
        var i = end;
        while (i < line.length()) {
            if (line.charAt(i) == '`') {
                var run = runEnd(line, i);
                if (run - i == length) {
                    return run;
                }
                i = run;
            } else {
                i++;
            }
        }
        return end;
    }

    private static int runEnd(String line, int start) {
        var end = start;
        while (end < line.length() && line.charAt(end) == line.charAt(start)) {
            end++;
        }
        return end;
    }

    /**
     * Which lines of {@code run}, the lines of one {@code ///} comment from their slashes on, javadoc keeps as written:
     * the lines of a fenced or an indented code block, those of the body of a {@code {@snippet :}} tag, and those of an
     * HTML block that starts with {@code <pre>}, {@code <textarea>}, {@code <script>} or {@code <style>}, up to the
     * line of its end tag. A wrap there would change the example the docs show, and in an indented code block the
     * continuation would not even be code. In a block quote, the lines of any HTML block are kept as well: the
     * continuation does not repeat the {@code >}, and an HTML block has no lazy continuation lines, so the words after
     * the break would leave the quote.
     *
     * <p>A line is code by the lines before it: an indented line after a blank line is code, after a line of text it is
     * text, after a snippet, which javadoc shows as a block of its own, code again, and in an HTML block, HTML. And the
     * indentation that counts is what is left after javadoc removes the indentation that all lines of the comment
     * share. So it takes the whole run, which javac reads as one comment from JDK 23 on (JEP 467).
     *
     * <p>This is not a CommonMark parser. Where it cannot tell, it takes a line for code, which then stays as long as
     * it is. It does not follow the indentation of list items, for one: a line indented by four blanks after a blank
     * line is taken for code also where it continues a list item.
     */
    static BitSet verbatimLines(List<String> run) {
        var contents = contents(run);
        // Javadoc reads a line with more slashes as Markdown with a slash in front, and a wrap would continue it with
        // all its slashes, which javadoc shows as a slash in the text. A comment of such lines only is not taken for
        // Markdown, though, see JavaCommentsHelper.
        var markdown = false;
        for (var line : run) {
            markdown |= !line.startsWith("/", PREFIX.length());
        }
        var blocks = new BlockScanner();
        var verbatim = new BitSet();
        for (var i = 0; i < run.size(); i++) {
            if (blocks.isVerbatim(contents.get(i), i + 1 < run.size() ? contents.get(i + 1) : "")
                    || (markdown && run.get(i).startsWith("/", PREFIX.length()))) {
                verbatim.set(i);
            }
        }
        return verbatim;
    }

    /** What javadoc reads in a line of a {@code ///} comment, for its links and tags. */
    enum LineKind {
        /** Markdown text, where javadoc reads links and tags. */
        TEXT,
        /** A line of an HTML block, which CommonMark passes through, links and all; javadoc still reads its tags. */
        HTML,
        /** A line of a fenced code block or of the body of a snippet, where javadoc reads neither. */
        CODE,
        /**
         * A line of an indented code block, where javadoc reads neither, as far as the scanner tells: it does not
         * follow the indentation of list items, and such a line can be a paragraph of one.
         */
        INDENTED_CODE
    }

    /** What javadoc reads in each line of {@code run}, the lines of one {@code ///} comment. */
    static List<LineKind> lineKinds(List<String> run) {
        var contents = contents(run);
        var blocks = new BlockScanner();
        var kinds = new ArrayList<LineKind>();
        for (var i = 0; i < run.size(); i++) {
            blocks.isVerbatim(contents.get(i), i + 1 < run.size() ? contents.get(i + 1) : "");
            kinds.add(blocks.kind);
        }
        return kinds;
    }

    /** The lines of {@code run} after their slashes and the indentation they share, with their tabs expanded. */
    private static List<String> contents(List<String> run) {
        // javac counts the blanks, tabs and form feeds after the slashes of each line that has text.
        var shared = Integer.MAX_VALUE;
        for (var line : run) {
            var text = PREFIX.length();
            while (text < line.length() && " \t\f".indexOf(line.charAt(text)) >= 0) {
                text++;
            }
            if (text < line.length()) {
                shared = Math.min(shared, text - PREFIX.length());
            }
        }
        var start = PREFIX.length() + (shared == Integer.MAX_VALUE ? 0 : shared);
        var contents = new ArrayList<String>();
        for (var line : run) {
            contents.add(expandTabs(line.length() > start ? line.substring(start) : ""));
        }
        return contents;
    }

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

    /** Replaces the tabs of {@code text} with blanks up to the next multiple of four columns, as CommonMark does. */
    private static String expandTabs(String text) {
        if (text.indexOf('\t') < 0) {
            return text;
        }
        var expanded = new StringBuilder();
        for (var i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\t') {
                do {
                    expanded.append(' ');
                } while (expanded.length() % 4 != 0);
            } else {
                expanded.append(text.charAt(i));
            }
        }
        return expanded.toString();
    }

    /** Reads the lines of a {@code ///} comment one after the other, without its shared indentation and tabs. */
    private static final class BlockScanner {

        /** The block that the lines so far leave open, as far as it decides what the next line is. */
        private enum Leaf {
            /** None, or one that ends with its line, such as a heading. */
            NONE,
            PARAGRAPH,
            FENCED_CODE,
            INDENTED_CODE,
            /** An HTML block of type 1, which ends with the line of its end tag. */
            RAW_HTML,
            /** Another HTML block, which ends with its end marker or at a blank line. */
            HTML,
            /** A table, whose rows go on up to a blank line or another block. */
            TABLE
        }

        private Leaf leaf = Leaf.NONE;

        /** The number of block quotes the open paragraph is in. */
        private int paragraphQuotes;

        /**
         * The opening fence of the open fenced code block, the number of block quotes it is in, and its indentation in
         * the innermost of them.
         */
        private String fence = "";

        private int fenceQuotes;

        private int fenceIndent;

        /** What ends the open HTML block: its end marker, or nothing for a blank line. */
        private String htmlEnd = "";

        /** Whether the open HTML block is in a block quote, and the indentation of the list item it is in, if any. */
        private boolean htmlQuoted;

        private int htmlIndent;

        /** The braces of a {@code {@snippet}} tag that are still open. */
        private int snippetBraces;

        /** Whether a {@code <pre>} or one of the other three raw elements is open, in the text or in an HTML block. */
        private boolean inRawElement;

        /** What javadoc reads in the line read last. */
        private LineKind kind = LineKind.TEXT;

        /** Reads the next line, and returns whether javadoc keeps it as written. */
        boolean isVerbatim(String line, String next) {
            kind = LineKind.TEXT;
            boolean verbatim;
            if (snippetBraces > 0) {
                // Javadoc takes the body of a snippet out of the Markdown, so the body leaves the blocks as they were.
                kind = LineKind.CODE;
                verbatim = true;
            } else {
                verbatim = readBlock(line, next);
                if (leaf == Leaf.FENCED_CODE || leaf == Leaf.INDENTED_CODE) {
                    return verbatim;
                }
                verbatim |= readRawElements(line);
            }
            var snippetEnd = readSnippets(line);
            if (snippetEnd >= 0) {
                // Javadoc shows a snippet as a block of its own, which ends the paragraph: an indented line after it is
                // code. The text after it on its line starts no paragraph either, but on a line of its own it would,
                // so a line with text after a snippet is not wrapped.
                if (leaf == Leaf.PARAGRAPH) {
                    leaf = Leaf.NONE;
                }
                verbatim |= !line.substring(snippetEnd).isBlank();
            }
            return verbatim;
        }

        private boolean readBlock(String line, String next) {
            switch (leaf) {
                case FENCED_CODE -> {
                    kind = LineKind.CODE;
                    if (closesFence(line)) {
                        leaf = Leaf.NONE;
                    }
                    return true;
                }
                case RAW_HTML -> {
                    kind = LineKind.HTML;
                    if (RAW_HTML_BLOCK_END.matcher(line).find()) {
                        leaf = Leaf.NONE;
                    }
                    return true;
                }
                default -> {}
            }
            var quotes = QUOTE_MARKERS.matcher(line);
            quotes.lookingAt();
            var quoted = line.substring(quotes.end());
            var containers = CONTAINER_MARKERS.matcher(line);
            containers.lookingAt();
            var rest = line.substring(containers.end());
            var word = rest.substring(0, wordEnd(rest, 0));
            // A line in more block quotes than the open paragraph opens a quote, which the paragraph cannot continue
            // into; in fewer, it is a lazy continuation of the paragraph.
            var quoteDepth = count(quotes.group(), '>');
            var continuesParagraph = leaf == Leaf.PARAGRAPH && quoteDepth <= paragraphQuotes;
            if (BLOCK_TAG.matcher(line).lookingAt()
                    && !(indentation(line) >= CODE_INDENT && (leaf == Leaf.NONE || leaf == Leaf.INDENTED_CODE))) {
                // Javadoc reads the text of a block tag as Markdown of its own, which starts with a paragraph: the
                // blocks open before the tag end there. In an indented code block the line is code, not a tag.
                leaf = Leaf.PARAGRAPH;
                paragraphQuotes = quoteDepth;
                return false;
            }
            if (leaf == Leaf.HTML) {
                if ((htmlQuoted && quotes.end() == 0) || (!quoted.isBlank() && indentation(quoted) < htmlIndent)) {
                    // A line without the quote marker ends the quote, and a line indented less than the text of the
                    // list item ends the item: an HTML block has no lazy continuation lines, so it ends with them.
                    leaf = Leaf.NONE;
                } else {
                    kind = LineKind.HTML;
                    var content = htmlQuoted ? quoted : line;
                    if (htmlEnd.isEmpty() ? content.isBlank() : content.contains(htmlEnd)) {
                        leaf = Leaf.NONE;
                        return (htmlQuoted && !content.isBlank()) || goesOnAfter(content, htmlEnd, 0);
                    }
                    // The text of a <pre> in the HTML block is kept as written all the same.
                    return startsRawHtmlBlock(rest, word) || (htmlQuoted && !content.isBlank());
                }
            }
            if (quoted.isBlank()) {
                // A blank line ends any block but code, and after it, an indented line is code all the same.
                leaf = Leaf.NONE;
                return false;
            }
            // An indented code block cannot interrupt a paragraph, so an indented line after text continues it.
            if ((indentation(quoted) >= CODE_INDENT && !continuesParagraph)
                    || LIST_ITEM_STARTING_WITH_CODE.matcher(quoted).lookingAt()) {
                kind = LineKind.INDENTED_CODE;
                leaf = Leaf.INDENTED_CODE;
                return true;
            }
            // A fence counts however far it is indented: in a nested list item it is, and wrongly taken for code, the
            // lines after it only stay long.
            var fenceMatcher = CODE_FENCE.matcher(rest);
            if (fenceMatcher.matches()) {
                fence = fenceMatcher.group(1) != null ? fenceMatcher.group(1) : fenceMatcher.group(2);
                fenceQuotes = count(containers.group(), '>');
                fenceIndent = indentInQuote(line, containers.end());
                kind = LineKind.CODE;
                leaf = Leaf.FENCED_CODE;
                return true;
            }
            if (startsRawHtmlBlock(rest, word)) {
                return true;
            }
            if (HTML_BLOCK_START.matcher(word).lookingAt()
                    || (!continuesParagraph && HTML_TAG_LINE.matcher(rest).matches())) {
                // Up to its end, the lines of an HTML block are HTML, also where they are indented. In a block quote,
                // a wrap would move the words after the break out of the quote.
                kind = LineKind.HTML;
                htmlEnd = htmlBlockEnd(word);
                htmlQuoted = containers.group().indexOf('>') >= 0;
                // A list item in the quote, if any; a quote in a list item ends at a line without its marker.
                var listItem = containers.group().substring(quotes.end());
                htmlIndent = listItem.isBlank() || listItem.indexOf('>') >= 0 ? 0 : listItem.length();
                var endsOnItsLine = !htmlEnd.isEmpty() && rest.indexOf(htmlEnd, 2) >= 0;
                leaf = endsOnItsLine ? Leaf.NONE : Leaf.HTML;
                return htmlQuoted || (endsOnItsLine && goesOnAfter(rest, htmlEnd, 2));
            }
            // A row of a table ends with its line, and the words after a break would make a row of their own: javadoc
            // reads tables as GitHub does. A row that starts with a pipe is never wrapped anyway, see mayWrap, but one
            // without is.
            if (leaf == Leaf.TABLE
                    && !ATX_HEADING.matcher(rest).lookingAt()
                    && !RULE.matcher(rest).matches()) {
                return true;
            }
            if (!continuesParagraph && startsTable(rest, next)) {
                leaf = Leaf.TABLE;
                return true;
            }
            if (SINGLE_LINE_BLOCK.matcher(rest).lookingAt()
                    || RULE.matcher(rest).matches()) {
                leaf = Leaf.NONE;
            } else {
                if (!continuesParagraph) {
                    paragraphQuotes = quoteDepth;
                }
                leaf = Leaf.PARAGRAPH;
            }
            return false;
        }

        /**
         * Whether {@code text} goes on after the end marker {@code end} of an HTML block of the types 2 to 5. That text
         * belongs to the block, but wrapped onto a line of its own it would start a paragraph, which an indented line
         * after it would continue instead of being code. Called only where the block has an end marker or the line is
         * blank.
         */
        private static boolean goesOnAfter(String text, String end, int from) {
            var index = text.indexOf(end, from);
            return index >= 0 && !text.substring(index + end.length()).isBlank();
        }

        /** Whether {@code word}, the first word of {@code rest}, starts a raw HTML block, such as {@code <pre>}. */
        private boolean startsRawHtmlBlock(String rest, String word) {
            if (!RAW_HTML_BLOCK.matcher(word).lookingAt()) {
                return false;
            }
            kind = LineKind.HTML;
            leaf = RAW_HTML_BLOCK_END.matcher(rest).find() ? Leaf.NONE : Leaf.RAW_HTML;
            return true;
        }

        /**
         * What ends the HTML block that starts with {@code word}: the end marker of a comment, a processing
         * instruction, a declaration or a CDATA section, the types 2 to 5, and nothing for the others, which end at a
         * blank line.
         */
        private static String htmlBlockEnd(String word) {
            if (word.startsWith("<!--")) {
                return "-->";
            } else if (word.startsWith("<?")) {
                return "?>";
            } else if (word.startsWith("<![CDATA[")) {
                return "]]>";
            } else if (word.startsWith("<!")) {
                return ">";
            }
            return "";
        }

        /**
         * Whether {@code line} closes the open fenced code block: in as many block quotes, a fence at least as long,
         * and indented by at most three blanks more than the opening fence. CommonMark allows three blanks in the
         * container of the block, whose indentation the opening fence stands for: a fence indented further is code,
         * such as a fence in a text block of the example.
         */
        private boolean closesFence(String line) {
            var start = skipWhitespace(line, 0);
            for (var i = 0; i < fenceQuotes; i++) {
                if (!line.startsWith(">", start)) {
                    return false;
                }
                start = skipWhitespace(line, start + 1);
            }
            var end = start;
            while (end < line.length() && line.charAt(end) == fence.charAt(0)) {
                end++;
            }
            return end - start >= fence.length()
                    && line.substring(end).isBlank()
                    && indentInQuote(line, start) <= fenceIndent + 3;
        }

        /**
         * The column of {@code index} in {@code line} counted from the text of the innermost block quote: after the
         * last {@code >} before it and the blank after that, or from the start of the line.
         */
        private static int indentInQuote(String line, int index) {
            var quote = line.lastIndexOf('>', index - 1);
            if (quote < 0) {
                return index;
            }
            var text = line.startsWith(" ", quote + 1) ? quote + 2 : quote + 1;
            return Math.max(0, index - text);
        }

        /**
         * Whether {@code rest}, a line without its container markers, is the header row of a table: {@code next} is a
         * delimiter row with as many cells. Both need a pipe; a row of hyphens alone is a heading underline. Javadoc
         * does not let a table interrupt a paragraph.
         */
        private static boolean startsTable(String rest, String next) {
            var containers = CONTAINER_MARKERS.matcher(next);
            containers.lookingAt();
            var delimiterRow = next.substring(containers.end());
            return rest.indexOf('|') >= 0
                    && delimiterRow.indexOf('|') >= 0
                    && TABLE_DELIMITER_ROW.matcher(delimiterRow).matches()
                    && cells(rest) == cells(delimiterRow);
        }

        /** The number of cells of a table row: the pipes that are not escaped, but not a leading or trailing one. */
        private static int cells(String row) {
            var cells = row.strip();
            if (cells.startsWith("|")) {
                cells = cells.substring(1);
            }
            // An escaped trailing pipe is no cell either way: the loop below skips it.
            if (cells.endsWith("|")) {
                cells = cells.substring(0, cells.length() - 1);
            }
            var count = 1;
            for (var i = 0; i < cells.length(); i++) {
                if (cells.charAt(i) == '\\') {
                    i++;
                } else if (cells.charAt(i) == '|') {
                    count++;
                }
            }
            return count;
        }

        private static int count(String text, char c) {
            var count = 0;
            for (var i = 0; i < text.length(); i++) {
                if (text.charAt(i) == c) {
                    count++;
                }
            }
            return count;
        }

        private static int indentation(String line) {
            var indentation = 0;
            while (indentation < line.length() && line.charAt(indentation) == ' ') {
                indentation++;
            }
            return indentation;
        }

        /**
         * Reads the tags of a {@code <pre>} and the other three raw elements in {@code line}, also where they do not
         * start it, and returns whether part of the line is their text: javadoc passes the tags through, and the
         * browser shows that text as written. A tag in a code span is text.
         */
        private boolean readRawElements(String line) {
            var rawText = false;
            var tag = RAW_TAG.matcher(line);
            var i = 0;
            while (i < line.length()) {
                var c = line.charAt(i);
                if (c == '<' && tag.region(i, line.length()).lookingAt()) {
                    inRawElement = tag.group(1).isEmpty();
                    i = tag.end();
                } else if (c == '`' && !inRawElement) {
                    i = codeSpanEnd(line, i);
                } else {
                    rawText |= inRawElement && !Character.isWhitespace(c);
                    i++;
                }
            }
            return rawText;
        }

        /**
         * Reads the {@code {@snippet}} tags of {@code line}, and returns where the first one that ended on it ends, or
         * -1 if none did. Javadoc ends a tag at the brace that matches its first, counting every brace of the body.
         * Outside a tag, a code span and a backslash escape keep a {@code {@snippet}} from being one.
         */
        private int readSnippets(String line) {
            var end = -1;
            var i = 0;
            while (i < line.length()) {
                var c = line.charAt(i);
                if (snippetBraces > 0) {
                    if (c == '{') {
                        snippetBraces++;
                    } else if (c == '}' && --snippetBraces == 0 && end < 0) {
                        end = i + 1;
                    }
                    i++;
                } else if (c == '\\') {
                    i += 2;
                } else if (c == '`') {
                    i = codeSpanEnd(line, i);
                } else if (line.startsWith(SNIPPET_TAG, i) && isTagNameEnd(line, i + SNIPPET_TAG.length())) {
                    snippetBraces = 1;
                    i += SNIPPET_TAG.length();
                } else {
                    i++;
                }
            }
            return end;
        }

        private static boolean isTagNameEnd(String line, int index) {
            return index == line.length() || line.charAt(index) == '}' || Character.isWhitespace(line.charAt(index));
        }
    }
}
