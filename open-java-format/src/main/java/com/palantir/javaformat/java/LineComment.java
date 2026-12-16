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

import com.google.common.base.CharMatcher;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** A single line of a slash comment, without its source indentation. */
final class LineComment {
    // The directive names JBang knows, from dev.jbang.source.parser.Directives.Names.
    private static final Set<String> JBANG_DIRECTIVE_NAMES = Set.of(
            "CDS",
            "COMPILE_OPTIONS",
            "DEPS",
            "DESCRIPTION",
            "DOCS",
            "FILES",
            "GAV",
            "GROOVY",
            "JAVA",
            "JAVAAGENT",
            "JAVAC_OPTIONS",
            "JAVA_OPTIONS",
            "KOTLIN",
            "MAIN",
            "MANIFEST",
            "MODULE",
            "NATIVE_OPTIONS",
            "NOINTEGRATIONS",
            "PREVIEW",
            "REPOS",
            "RUNTIME_OPTIONS",
            "SOURCES");

    // JBang's syntax: the name right after the slashes, then whitespace or the end of the line. A name with a prefix,
    // such as Quarkus's `//Q:CONFIG`, belongs to a build integration, so it is kept whatever follows the prefix.
    private static final Pattern JBANG_DIRECTIVE = Pattern.compile("//([A-Z]+:)?([A-Z_]+)(?=\\s|$)");

    // A line comment whose first word is a path: the command a shell runs.
    private static final Pattern SHELL_COMMAND = Pattern.compile("//+[^\\s/]+/");

    // Unicode whitespace counts as a space already. IDE markers must follow the slashes directly.
    private static final Pattern KEEP_AFTER_SLASHES = Pattern.compile("(?U:\\s)|noinspection|\\$NON-NLS-\\d+\\$");

    private final String text;
    private final String prefix;
    private final @Nullable MarkdownLineBreaks markdown;

    LineComment(String text) {
        this(text, text.substring(0, prefixLength(text)));
    }

    private LineComment(String text, String prefix) {
        this.text = text;
        this.prefix = prefix;
        markdown = prefix.equals(MarkdownLineBreaks.PREFIX) ? new MarkdownLineBreaks(text) : null;
    }

    static int prefixLength(String text) {
        var length = 0;
        while (length < text.length() && text.charAt(length) == '/') {
            length++;
        }
        return length;
    }

    String text() {
        return text;
    }

    boolean isJBangDirective() {
        var matcher = JBANG_DIRECTIVE.matcher(text);
        return matcher.lookingAt() && (matcher.group(1) != null || JBANG_DIRECTIVE_NAMES.contains(matcher.group(2)));
    }

    boolean isShellCommand() {
        return SHELL_COMMAND.matcher(text).lookingAt();
    }

    LineComment withMissingSpace() {
        var length = prefix.length();
        if (length < 2
                || length == text.length()
                || KEEP_AFTER_SLASHES
                        .matcher(text)
                        .region(length, text.length())
                        .lookingAt()) {
            return this;
        }
        return new LineComment(prefix + " " + text.substring(length), prefix);
    }

    /** Appends wrapped lines directly to the result shared by all lines of the comment tok. */
    void wrapInto(List<String> result, int width) {
        withMissingSpace().wrapAsWritten(result, width);
    }

    /**
     * Appends the line, wrapped, to {@code result} with the slashes and the spacing after them as it has them: a line
     * of a run of {@code ///} lines gets its space by the rule for the run, see
     * {@link JavaCommentsHelper#addMissingSpaces(List)}.
     */
    void wrapAsWritten(List<String> result, int width) {
        var line = this;
        // Eclipse reads the markers only on the line of their literal.
        if (NonNlsMarkers.isMarkersOnly(line.text)) {
            result.add(line.text);
            return;
        }
        while (line.text.length() > width) {
            var index = line.lastBreak(width);
            if (index < 0) {
                break;
            }
            result.add(line.text.substring(0, index));
            // On a `///` line, the rest keeps the indentation that javadoc removes from the lines of a comment.
            var rest = markdown != null
                    ? MarkdownLineBreaks.continuation(line.text, index)
                    : prefix + line.text.substring(index);
            line = new LineComment(rest, prefix);
        }
        result.add(line.text);
    }

    // Leave the slashes and the first word on the line. A Markdown heading or table row never wraps.
    private int breakStart() {
        if (markdown == null) {
            return prefix.length() + 1;
        }
        return markdown.mayWrap() ? markdown.contentStart() + 1 : text.length();
    }

    /** The index of the first whitespace at which the line can be wrapped, or its length if there is none. */
    int firstBreak() {
        for (var i = breakStart(); i < text.length(); i++) {
            if (mayBreakAt(i)) {
                return i;
            }
        }
        return text.length();
    }

    /**
     * The index of the last whitespace up to {@code limit} at which the line can be wrapped, or -1 if there is
     * none.
     */
    int lastBreak(int limit) {
        var start = breakStart();
        for (var i = limit; i >= start; i--) {
            if (mayBreakAt(i)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Whether the line can be wrapped at {@code index}: at whitespace, but not at a no-break space such as U+00A0,
     * which is there to keep the words on either side of it on one line. On a {@code ///} line, which is
     * Markdown, the wrap must not change what javadoc makes of the line either, see
     * {@link MarkdownLineBreaks#mayBreakAt}.
     */
    boolean mayBreakAt(int index) {
        return CharMatcher.breakingWhitespace().matches(text.charAt(index))
                && (markdown == null || markdown.mayBreakAt(index));
    }
}
