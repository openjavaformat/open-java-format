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
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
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
    private final Set<Integer> verbatimLineStarts;

    public JavaCommentsHelper(JavaInput javaInput, JavaFormatterOptions options) {
        this.lineSeparator = javaInput.getLineSeparator();
        this.options = options;
        this.firstTokenIndex = javaInput.getTokens().get(0).getTok().getIndex();
        this.javadocFormatter = options.formatJavadoc() ? new JavadocFormatter(options.maxLineLength()) : null;
        this.verbatimLineStarts = findVerbatimLineStarts(javaInput);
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
            var wrapped = wrapLineComments(lines, verbatimLines(tok), column0, tok.getIndex());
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

    // JBang reads the directives of a script, such as `//DEPS info.picocli:picocli:4.7.6`, from the line comments
    // before its first line of code, and a shell runs the first line, `///usr/bin/env jbang "$0" "$@" ; exit $?`, when
    // the file is executed. A space after the slashes or a wrapped line breaks both, so these lines stay as written.
    // Check each line separately. From JDK 23 on, javac puts the shell line in one tok with the following `///`
    // lines. On every JDK, JavaInput can join aligned line comments after a block comment into one tok.
    // https://www.jbang.dev/documentation/jbang/latest/script-directives.html
    private boolean isJBangHeaderLine(LineComment line, int tokIndex, int lineIndex) {
        if (tokIndex >= firstTokenIndex) {
            return false;
        }
        var firstLine = tokIndex == 0 && lineIndex == 0;
        return line.isJBangDirective() || (firstLine && line.isShellCommand());
    }

    /**
     * Adds the missing space after the slashes of a line comment: {@code //foo} becomes {@code // foo}. Any Unicode
     * space counts as one, so a no-break space after the slashes is kept as it is. The IDE markers
     * {@code //noinspection} and {@code //$NON-NLS-n$} stay as written, since their tools recognise them only without
     * the space. {@link com.palantir.javaformat.doc.Comment#computeFlat()} applies the same rule to a comment that is
     * written flat, for which {@link #rewrite} is not called.
     */
    public static String addMissingSpace(String line) {
        return new LineComment(line).withMissingSpace().text();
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

    /** {@code lines}, the lines of a line comment tok, wrapped, except those set in {@code verbatim}. */
    private List<String> wrapLineComments(List<String> lines, BitSet verbatim, int column0, int tokIndex) {
        var result = new ArrayList<String>();
        var width = options.maxLineLength() - column0;
        for (var i = 0; i < lines.size(); i++) {
            // javac 23+ keeps source indentation on continuations. Read the slashes and measure the
            // width after removing it, since indentLineComments supplies the new indentation.
            var line = new LineComment(CharMatcher.whitespace().trimLeadingFrom(lines.get(i)));
            if (isJBangHeaderLine(line, tokIndex, i)) {
                result.add(line.text());
            } else if (verbatim.get(i)) {
                // A line that javadoc keeps as written is not wrapped, see verbatimLines(Tok).
                result.add(line.withMissingSpace().text());
            } else {
                line.wrapInto(result, width);
            }
        }
        return result;
    }

    /**
     * Which lines of {@code tok}, a line comment, javadoc keeps as written, so that they are not wrapped: those of a
     * code block, for one, see {@link MarkdownLineBreaks#verbatimLines}. Whether a line is code depends on the lines
     * before it. From JDK 23 on, javac hands over a run of {@code ///} lines as one comment tok, and before that as one
     * tok per line, so the runs are put together from all comment toks of the input at once, by
     * {@link #findVerbatimLineStarts}, and a line is looked up by where it starts, which is the same either way.
     */
    private BitSet verbatimLines(Tok tok) {
        var verbatim = new BitSet();
        if (verbatimLineStarts.isEmpty()) {
            return verbatim;
        }
        var lines = commentLines(tok);
        for (var i = 0; i < lines.size(); i++) {
            if (verbatimLineStarts.contains(lines.get(i).start())) {
                verbatim.set(i);
            }
        }
        return verbatim;
    }

    /** Between two lines of one {@code ///} comment, javac allows a line break and blanks before the slashes. */
    private static final Pattern MARKDOWN_LINE_BREAK = Pattern.compile("(?:\\r\\n|\\r|\\n)[ \\t\\f]*");

    /**
     * Where the {@code ///} lines of the input start that javadoc keeps as written. A run of {@code ///} lines is one
     * comment to javac 23 and later: the lines that follow one another, with only blanks before their slashes, as in
     * {@code JavaTokenizer}. A line with more slashes belongs to the run too.
     */
    private static Set<Integer> findVerbatimLineStarts(JavaInput input) {
        var text = input.getText();
        var starts = new HashSet<Integer>();
        var run = new ArrayList<CommentLine>();
        for (var token : input.getTokens()) {
            for (var toks : List.of(token.getToksBefore(), token.getToksAfter())) {
                for (var tok : toks) {
                    if (!tok.isSlashSlashComment()) {
                        continue;
                    }
                    for (var line : commentLines(tok)) {
                        // A line that is not a `///` line is not added, and the next one no longer follows the run.
                        if (!run.isEmpty() && !followsRun(text, run, line)) {
                            addVerbatimLineStarts(run, starts);
                            run.clear();
                        }
                        if (line.text().startsWith(MarkdownLineBreaks.PREFIX)) {
                            run.add(line);
                        }
                    }
                }
            }
        }
        addVerbatimLineStarts(run, starts);
        return starts;
    }

    /** Whether {@code line} starts on the line after the last line of {@code run}, with only blanks before it. */
    private static boolean followsRun(String text, List<CommentLine> run, CommentLine line) {
        var gapStart = run.get(run.size() - 1).end();
        var gapEnd = line.start();
        return MARKDOWN_LINE_BREAK.matcher(text).region(gapStart, gapEnd).matches();
    }

    private static void addVerbatimLineStarts(List<CommentLine> run, Set<Integer> starts) {
        // The lines as wrapLineComments writes them, so that the next run of the formatter reads the same.
        var lines = new ArrayList<String>();
        for (var line : run) {
            lines.add(addMissingSpace(CharMatcher.whitespace().trimTrailingFrom(line.text())));
        }
        var verbatim = MarkdownLineBreaks.verbatimLines(lines);
        for (var i = verbatim.nextSetBit(0); i >= 0; i = verbatim.nextSetBit(i + 1)) {
            starts.add(run.get(i).start());
        }
    }

    /**
     * A line of a line comment tok: where its slashes start in the input, where it ends before its line break, and its
     * text from the slashes on.
     */
    private record CommentLine(int start, int end, String text) {}

    private static List<CommentLine> commentLines(Tok tok) {
        var lines = new ArrayList<CommentLine>();
        var lineStart = tok.getPosition();
        for (var it = Newlines.lineIterator(tok.getOriginalText()); it.hasNext(); ) {
            var line = it.next();
            var lineBreak = Newlines.getLineEnding(line);
            var withoutBreak = lineBreak == null ? line : line.substring(0, line.length() - lineBreak.length());
            var indentation = Math.max(0, CharMatcher.whitespace().negate().indexIn(withoutBreak));
            lines.add(new CommentLine(
                    lineStart + indentation, lineStart + withoutBreak.length(), withoutBreak.substring(indentation)));
            lineStart += line.length();
        }
        return lines;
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
