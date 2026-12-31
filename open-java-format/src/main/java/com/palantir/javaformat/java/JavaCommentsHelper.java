/*
 * Copyright 2015 Google Inc.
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

import com.google.common.base.CharMatcher;
import com.palantir.javaformat.CommentsHelper;
import com.palantir.javaformat.Input.Tok;
import com.palantir.javaformat.Newlines;
import com.palantir.javaformat.java.javadoc.JavadocFormatter;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** {@code JavaCommentsHelper} extends {@link CommentsHelper} to rewrite Java comments. */
public final class JavaCommentsHelper implements CommentsHelper {

    private final String lineSeparator;
    private final JavaFormatterOptions options;

    /** Comments are numbered along with tokens, so the comments before the first line of code have smaller indices. */
    private final int firstTokenIndex;

    @Nullable
    private final JavadocFormatter javadocFormatter;

    /** Where the {@code ///} lines that javadoc keeps as written start in the input, see {@link #verbatimLines}. */
    private final Set<Integer> verbatimLineStarts = new HashSet<>();

    /**
     * The {@code ///} lines of the input by where they start, as they are written: with the missing space after their
     * slashes, and in a run of {@code ////} lines only without their tabs, see {@link #addMissingSpaces(List)}.
     */
    private final Map<Integer, String> spacedRunLines = new HashMap<>();

    public JavaCommentsHelper(JavaInput javaInput, JavaFormatterOptions options) {
        this.lineSeparator = javaInput.getLineSeparator();
        this.options = options;
        this.firstTokenIndex = javaInput.getTokens().get(0).getTok().getIndex();
        this.javadocFormatter = options.formatJavadoc() ? new JavadocFormatter(options.maxLineLength()) : null;
        for (var run : MarkdownRuns.of(javaInput)) {
            addRun(run);
        }
        for (var run : MarkdownRuns.asJavacReadsThem(javaInput)) {
            addVerbatimLines(run);
        }
    }

    @Override
    public String rewrite(Tok tok, int maxWidth, int column0) {
        if (!tok.isComment()) {
            return tok.getOriginalText();
        }
        String text = tok.getOriginalText();
        if (javadocFormatter != null && tok.isJavadocComment()) {
            text = javadocFormatter.formatJavadoc(text, column0);
        }
        List<String> lines = new ArrayList<>();
        Iterator<String> it = Newlines.lineIterator(text);
        while (it.hasNext()) {
            lines.add(CharMatcher.whitespace().trimTrailingFrom(it.next()));
        }
        if (tok.isSlashSlashComment()) {
            var wrapped = wrapLineComments(lines, verbatimLines(tok), spacedLines(tok), column0, tok.getIndex());
            return indentLineComments(wrapped, column0);
        } else if (javadocShaped(lines)) {
            return indentJavadoc(lines, column0);
        } else {
            return preserveIndentation(lines, column0);
        }
    }

    // For non-javadoc-shaped block comments, shift the entire block to the correct
    // column, but do not adjust relative indentation.
    private String preserveIndentation(List<String> lines, int column0) {
        StringBuilder builder = new StringBuilder();

        // find the leftmost non-whitespace character in all trailing lines
        int startCol = -1;
        for (int i = 1; i < lines.size(); i++) {
            int lineIdx = CharMatcher.whitespace().negate().indexIn(lines.get(i));
            if (lineIdx >= 0 && (startCol == -1 || lineIdx < startCol)) {
                startCol = lineIdx;
            }
        }

        // output the first line at the current column
        builder.append(lines.get(0));

        // output all trailing lines with plausible indentation
        for (int i = 1; i < lines.size(); ++i) {
            builder.append(lineSeparator).append(" ".repeat(column0));
            // check that startCol is valid index, e.g. for blank lines
            if (lines.get(i).length() >= startCol) {
                builder.append(lines.get(i).substring(startCol));
            } else {
                builder.append(lines.get(i));
            }
        }
        return builder.toString();
    }

    // Re-indents wrapped line comments. A line that ends where the comment was wrapped can end in a Unicode space
    // such as U+00A0, which String.trim() keeps and the next run's trimTrailingFrom drops, so it goes here already.
    private String indentLineComments(List<String> lines, int column0) {
        StringBuilder builder = new StringBuilder();
        builder.append(CharMatcher.whitespace().trimFrom(lines.get(0)));
        String indentString = " ".repeat(column0);
        for (int i = 1; i < lines.size(); ++i) {
            builder.append(lineSeparator)
                    .append(indentString)
                    .append(CharMatcher.whitespace().trimFrom(lines.get(i)));
        }
        return builder.toString();
    }

    /**
     * Adds the missing space after the slashes of a line comment: {@code //foo} becomes {@code // foo}. Any Unicode
     * space counts as one, so a no-break space after the slashes is kept as it is. The IDE markers
     * {@code //noinspection} and {@code //$NON-NLS-n$} stay as written, since their tools recognise them only without
     * the space. A run of {@code ///} lines gets the space by {@link #addMissingSpaces(List)} instead.
     */
    static String addMissingSpace(String line) {
        return new LineComment(line).withMissingSpace().text();
    }

    /**
     * The lines of {@code run}, a run of {@code ///} lines from their slashes on, with the missing space added after the
     * slashes. Javadoc removes the indentation that all lines of the comment share before it reads the Markdown, so a
     * blank added to some lines only would change the indentation of the others relative to them: a line indented by
     * four blanks under a {@code ///text} line would lose its code block when that line became {@code /// text}. So
     * when a line lacks the blank, as {@link #addMissingSpace} sees it, every line with text gets one right after its
     * three slashes, a line that has one already too, and javadoc reads the same comment.
     *
     * <p>A line with more slashes is a line of the comment too, which javadoc shows with a slash in front, so it holds
     * the shared indentation at none. A blank after all its slashes would change its text, and one after its first three
     * would turn a line of slashes into {@code /// ///}: a run with such a line stays as written. A run of such lines
     * only, which javadoc also reads with a slash in front of each line, is formatted as ordinary line comments are:
     * each of its lines gets the space after all its slashes and loses its tabs by {@link LineComment#normalized}, as a
     * {@code //} comment's.
     */
    static List<String> addMissingSpaces(List<String> run) {
        var markdown = false;
        var moreSlashes = false;
        var lacking = false;
        for (var line : run) {
            if (line.startsWith(MarkdownLineBreaks.PREFIX)) {
                var slash = line.startsWith("/", MarkdownLineBreaks.PREFIX.length());
                moreSlashes |= slash;
                markdown |= !slash;
            }
            lacking |= !addMissingSpace(line).equals(line);
        }
        var result = new ArrayList<String>();
        for (var line : run) {
            if (!markdown) {
                result.add(new LineComment(line).normalized().text());
            } else if (!moreSlashes && lacking && hasText(line)) {
                result.add(line.substring(0, MarkdownLineBreaks.PREFIX.length())
                        + " "
                        + line.substring(MarkdownLineBreaks.PREFIX.length()));
            } else {
                result.add(line);
            }
        }
        return result;
    }

    /** Whether {@code line}, a {@code ///} line, has text after its slashes. */
    private static boolean hasText(String line) {
        return CharMatcher.whitespace().negate().indexIn(line, MarkdownLineBreaks.PREFIX.length()) >= 0;
    }

    /**
     * The text of {@code tok} with the missing space after the slashes of a line comment added, and its tabs replaced,
     * as {@link #rewrite} does it: a line of a JBang script's header as written, see {@link LineComment#isJBangHeader},
     * the lines of a run of {@code ///} lines as {@link #spacedRunLines} has them, the others by
     * {@link LineComment#normalized}. The run of a trailing comment can go on in lines that are not in its column,
     * which are toks of their own, so the tok alone does not tell whether its lines get a blank. The line breaks and
     * the blanks before the slashes stay. The whitespace at the end of a line goes, as in {@link #rewrite}: it is not
     * written, so the layout must not count it.
     */
    @Override
    public String flatText(Tok tok) {
        var text = tok.getOriginalText();
        if (!tok.isSlashSlashComment()) {
            return text;
        }
        var spaced = spacedLines(tok);
        var result = new StringBuilder();
        var i = 0;
        for (var it = Newlines.lineIterator(text); it.hasNext(); i++) {
            var line = it.next();
            var lineBreak = Newlines.getLineEnding(line);
            var withoutBreak = lineBreak == null ? line : line.substring(0, line.length() - lineBreak.length());
            var indentation = withoutBreak.length()
                    - CharMatcher.whitespace().trimLeadingFrom(withoutBreak).length();
            var comment = CharMatcher.whitespace().trimFrom(withoutBreak);
            var spacedLine = spaced.get(i);
            var lineComment = new LineComment(comment);
            String flat;
            if (lineComment.isJBangHeader(tok.getIndex(), i, firstTokenIndex)) {
                flat = comment;
            } else {
                flat = spacedLine != null
                        ? spacedLine
                        : lineComment.normalized().text();
            }
            result.append(withoutBreak, 0, indentation).append(flat).append(lineBreak == null ? "" : lineBreak);
        }
        return result.toString();
    }

    /**
     * The length of what stays on the first line of a line comment however it is wrapped: the slashes and the first
     * word, and of a {@code ///} line whatever else {@link MarkdownLineBreaks} keeps with them. It is where
     * {@link #wrapLineComments} would break the line first. Only the first line of {@code text} counts because
     * {@link JavaInput} joins a trailing comment and its continuations into one comment on every JDK.
     */
    public static int firstWordLength(String text) {
        var line = text.substring(0, Newlines.lineEnd(text, 0, text.length()));
        return new LineComment(line).firstBreak();
    }

    /**
     * {@code lines}, the lines of a line comment tok, wrapped, except those set in {@code verbatim}, and with the
     * missing space after the slashes added and the tabs replaced: the lines of a run of {@code ///} lines as
     * {@code spaced} has them by their index, see {@link #addMissingSpaces(List)}, the others by
     * {@link LineComment#normalized}.
     */
    private List<String> wrapLineComments(
            List<String> lines, BitSet verbatim, Map<Integer, String> spaced, int column0, int tokIndex) {
        var result = new ArrayList<String>();
        var width = options.maxLineLength() - column0;
        for (var i = 0; i < lines.size(); i++) {
            // javac 23+ keeps source indentation on continuations. Read the slashes and measure the
            // width after removing it, since indentLineComments supplies the new indentation.
            var line = new LineComment(CharMatcher.whitespace().trimLeadingFrom(lines.get(i)));
            if (line.isJBangHeader(tokIndex, i, firstTokenIndex)) {
                result.add(line.text());
                continue;
            }
            var spacedLine = spaced.get(i);
            line = spacedLine != null ? new LineComment(spacedLine) : line.normalized();
            if (verbatim.get(i)) {
                // A line that javadoc keeps as written is not wrapped, see verbatimLines(Tok).
                result.add(line.text());
            } else {
                line.wrapAsWritten(result, width);
            }
        }
        return result;
    }

    /**
     * Which lines of {@code tok}, a line comment, javadoc keeps as written, so that they are not wrapped: those of a
     * code block, for one, see {@link MarkdownLineBreaks#verbatimLines}. Whether a line is code depends on the lines
     * before it. From JDK 23 on, javac hands over a run of {@code ///} lines as one comment tok, and before that as one
     * tok per line, so the runs are put together from all comment toks of the input at once, see {@link MarkdownRuns},
     * and a line is looked up by where it starts, which is the same either way.
     */
    private BitSet verbatimLines(Tok tok) {
        var verbatim = new BitSet();
        if (verbatimLineStarts.isEmpty()) {
            return verbatim;
        }
        var lines = MarkdownRuns.lines(tok);
        for (var i = 0; i < lines.size(); i++) {
            if (verbatimLineStarts.contains(lines.get(i).start())) {
                verbatim.set(i);
            }
        }
        return verbatim;
    }

    /**
     * The lines of {@code tok}, a line comment, that are in a run of {@code ///} lines, by their index in the tok, as
     * {@link #spacedRunLines} has them. Like {@link #verbatimLines}, this is looked up from the runs: whether a line
     * gets a blank, and whether it loses its tabs, depends on the other lines of its run.
     */
    private Map<Integer, String> spacedLines(Tok tok) {
        if (spacedRunLines.isEmpty()) {
            return Map.of();
        }
        var spaced = new HashMap<Integer, String>();
        var lines = MarkdownRuns.lines(tok);
        for (var i = 0; i < lines.size(); i++) {
            var line = spacedRunLines.get(lines.get(i).start());
            if (line != null) {
                spaced.put(i, line);
            }
        }
        return spaced;
    }

    /**
     * Adds the lines of {@code run}, a run as the formatter reads it, to {@link #spacedRunLines}, as
     * {@link #addMissingSpaces(List)} returns them.
     */
    private void addRun(List<MarkdownRuns.Line> run) {
        var lines = new ArrayList<String>();
        for (var line : run) {
            lines.add(CharMatcher.whitespace().trimTrailingFrom(line.text()));
        }
        var spaced = addMissingSpaces(lines);
        for (var i = 0; i < run.size(); i++) {
            spacedRunLines.put(run.get(i).start(), spaced.get(i));
        }
    }

    /**
     * Adds where the lines of {@code run} that javadoc keeps as written start to {@link #verbatimLineStarts}. Whether a
     * line is code depends on the lines javadoc reads with it, so {@code run} is a run as javac reads it, with the shell
     * line of a JBang script, see {@link MarkdownRuns#asJavacReadsThem}. Its lines are read as wrapLineComments writes
     * them, so that the next run of the formatter reads the same: with their missing space, and a JBang header line as
     * written.
     */
    private void addVerbatimLines(List<MarkdownRuns.Line> run) {
        var lines = new ArrayList<String>();
        for (var line : run) {
            var spaced = spacedRunLines.get(line.start());
            lines.add(spaced != null ? spaced : CharMatcher.whitespace().trimTrailingFrom(line.text()));
        }
        var verbatim = MarkdownLineBreaks.verbatimLines(lines);
        for (var i = verbatim.nextSetBit(0); i >= 0; i = verbatim.nextSetBit(i + 1)) {
            verbatimLineStarts.add(run.get(i).start());
        }
    }

    // Remove leading whitespace (trailing was already removed), and re-indent.
    // Add a +1 indent before '*', and add the '*' if necessary.
    private String indentJavadoc(List<String> lines, int column0) {
        StringBuilder builder = new StringBuilder();
        builder.append(lines.get(0).trim());
        int indent = column0 + 1;
        String indentString = " ".repeat(indent);
        for (int i = 1; i < lines.size(); ++i) {
            builder.append(lineSeparator).append(indentString);
            String line = lines.get(i).trim();
            if (!line.startsWith("*")) {
                builder.append("* ");
            }
            builder.append(line);
        }
        return builder.toString();
    }

    // Returns true if the comment looks like javadoc
    private static boolean javadocShaped(List<String> lines) {
        Iterator<String> it = lines.iterator();
        if (!it.hasNext()) {
            return false;
        }
        String first = it.next().trim();
        // if it's actually javadoc, we're done
        if (first.startsWith("/**")) {
            return true;
        }
        // if it's a block comment, check all trailing lines for '*'
        if (!first.startsWith("/*")) {
            return false;
        }
        while (it.hasNext()) {
            if (!it.next().trim().startsWith("*")) {
                return false;
            }
        }
        return true;
    }
}
