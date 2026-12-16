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

import static java.util.regex.Pattern.COMMENTS;

import com.palantir.javaformat.Input;
import com.palantir.javaformat.java.MarkdownLineBreaks.LineKind;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The types that the {@code ///} comments of an input refer to, for {@link RemoveUnusedImports}: a link such as
 * {@code [Field]}, {@code [the field][Field]} or {@code [List#of(Object\[\])]}, and a tag such as {@code {@link Field}}
 * or {@code @throws IOException}. javac reads them only from JDK 23 on, where a {@code ///} comment is a doc comment;
 * before, it is a line comment, and an import that only such a comment uses would go. So they are read here, on every
 * JDK, and the imports are the same on all of them, and in the native image.
 *
 * <p>The rules follow javac's: a reference link whose label is a reference to a program element and has no link
 * reference definition, outside code spans, fenced code blocks and HTML blocks, and a tag outside code. Where they read
 * more than javac, an import stays that javac would let go, on every JDK alike; reading less would make the imports
 * depend on the JDK. So the links of an indented code block count, which the scanner cannot tell from a paragraph of a
 * list item.
 */
final class MarkdownDocReferences {

    /**
     * A reference to a program element, as javac's {@code ReferenceParser} takes it: a module, a type, a member and the
     * types of its parameters, each but the type optional.
     */
    private static final Pattern REFERENCE = Pattern.compile("""
        (?:[\\w.]+/)?
        (?<type>[\\p{L}_$][\\p{L}\\p{N}_$]*(?:\\.[\\p{L}_$][\\p{L}\\p{N}_$]*)*)?
        (?<member>\\#(?:[\\p{L}_$][\\p{L}\\p{N}_$]*|<init>)?(?:\\((?<parameters>[^()]*)\\))?)?
        """, COMMENTS);

    /** The first name of a type, the one an import declares: {@code Map} of {@code Map.Entry[]}. */
    private static final Pattern FIRST_NAME = Pattern.compile("[\\p{L}_$][\\p{L}\\p{N}_$]*");

    /** An inline tag whose first word is a reference; a backslash before it makes it text. */
    private static final Pattern INLINE_TAG = Pattern.compile("(?<!\\\\)\\{@(?:link|linkplain|value)\\s+([^\\s}]+)");

    /** A block tag whose first word is a reference, which starts its line. */
    private static final Pattern BLOCK_TAG = Pattern.compile("\\s*@(?:see|throws|exception)\\s+(\\S+)");

    /** A link reference definition, {@code [label]: destination}, after which the label is no reference. */
    private static final Pattern DEFINITION = Pattern.compile(" {0,3}\\[([^\\[\\]]+)]:\\s*\\S.*");

    private MarkdownDocReferences() {}

    /** Takes out of {@code names} each simple name that a {@code ///} comment among {@code toks} refers to. */
    static void removeReferencedNames(String text, Iterable<? extends Input.Tok> toks, Set<String> names) {
        for (var run : MarkdownRuns.of(text, toks)) {
            if (names.isEmpty()) {
                return;
            }
            var lines = new ArrayList<String>();
            for (var line : run) {
                lines.add(line.text().stripTrailing());
            }
            var kinds = MarkdownLineBreaks.lineKinds(lines);
            var definitions = new HashSet<String>();
            var definitionLines = definitions(lines, kinds, definitions);
            for (var i = 0; i < lines.size(); i++) {
                var content = withoutCodeSpans(lines.get(i).substring(MarkdownLineBreaks.PREFIX.length()));
                switch (kinds.get(i)) {
                    // A line the scanner takes for indented code can be a paragraph of a list item, where javac reads
                    // the links: they count, which at worst keeps an import that javac lets go, on every JDK alike.
                    case TEXT, INDENTED_CODE -> {
                        if (!definitionLines.contains(i)) {
                            readLinks(content, definitions, names);
                        }
                        readTags(content, names);
                    }
                    case HTML -> readTags(content, names);
                    case CODE -> {}
                }
            }
        }
    }

    /**
     * Adds the labels of the link reference definitions of {@code lines} to {@code labels}, and returns the numbers of
     * their lines. A definition cannot interrupt a paragraph, so one counts only at the start of the comment, after a
     * blank line or after another definition: a stricter rule than CommonMark's, which leaves more links references.
     */
    private static Set<Integer> definitions(List<String> lines, List<LineKind> kinds, Set<String> labels) {
        var definitionLines = new HashSet<Integer>();
        var blockStart = true;
        for (var i = 0; i < lines.size(); i++) {
            var content = lines.get(i).substring(MarkdownLineBreaks.PREFIX.length());
            var definition = DEFINITION.matcher(content.startsWith(" ") ? content.substring(1) : content);
            if (kinds.get(i) == LineKind.TEXT && blockStart && definition.matches()) {
                labels.add(normalize(definition.group(1)));
                definitionLines.add(i);
                continue;
            }
            blockStart = content.isBlank();
        }
        return definitionLines;
    }

    /** A link label as CommonMark matches it to a definition: without case, and with its whitespace collapsed. */
    private static String normalize(String label) {
        return label.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    /** {@code content} with the text of its code spans, backticks included, replaced by blanks. */
    private static String withoutCodeSpans(String content) {
        var text = new StringBuilder(content);
        var i = 0;
        while (i < content.length()) {
            var c = content.charAt(i);
            if (c == '\\') {
                i += 2;
            } else if (c == '`') {
                var end = MarkdownLineBreaks.codeSpanEnd(content, i);
                for (var j = i; j < end; j++) {
                    text.setCharAt(j, ' ');
                }
                i = end;
            } else {
                i++;
            }
        }
        return text.toString();
    }

    /**
     * Reads the reference links of {@code content}: a shortcut {@code [label]}, a collapsed {@code [label][]} and a
     * full {@code [text][label]}, but not an inline link, {@code [text](destination)}.
     */
    private static void readLinks(String content, Set<String> definitions, Set<String> names) {
        var i = 0;
        while (i < content.length()) {
            var c = content.charAt(i);
            if (c == '\\') {
                i += 2;
            } else if (c != '[') {
                i++;
            } else {
                var end = labelEnd(content, i);
                if (end < 0) {
                    i++;
                    continue;
                }
                var label = content.substring(i + 1, end);
                var next = end + 1;
                if (content.startsWith("(", next)) {
                    i = next;
                    continue;
                }
                if (content.startsWith("[", next)) {
                    var secondEnd = labelEnd(content, next);
                    if (secondEnd >= 0) {
                        var second = content.substring(next + 1, secondEnd);
                        readReference(second.isBlank() ? label : second, definitions, names);
                        i = secondEnd + 1;
                        continue;
                    }
                }
                readReference(label, definitions, names);
                i = next;
            }
        }
    }

    /**
     * The index of the bracket that closes the label opened at {@code start}, or -1 if there is none: a label cannot
     * hold a bracket that is not escaped.
     */
    private static int labelEnd(String content, int start) {
        var i = start + 1;
        while (i < content.length()) {
            var c = content.charAt(i);
            if (c == '\\') {
                i += 2;
            } else if (c == '[') {
                return -1;
            } else if (c == ']') {
                return i;
            } else {
                i++;
            }
        }
        return -1;
    }

    /** Reads the tags of {@code content} that name a program element. */
    private static void readTags(String content, Set<String> names) {
        var inlineTag = INLINE_TAG.matcher(content);
        while (inlineTag.find()) {
            readReference(inlineTag.group(1), Set.of(), names);
        }
        var blockTag = BLOCK_TAG.matcher(content);
        // `@see "text"` and `@see <a href=...>` name no program element.
        if (blockTag.lookingAt()
                && !blockTag.group(1).startsWith("\"")
                && !blockTag.group(1).startsWith("<")) {
            readReference(blockTag.group(1), Set.of(), names);
        }
    }

    /**
     * Takes out of {@code names} the first name of the type and of each parameter type of {@code label}, if it is a
     * reference to a program element and no definition names it. An escaped pair of brackets, {@code \[\]}, is an
     * array type, as in javac.
     */
    private static void readReference(String label, Set<String> definitions, Set<String> names) {
        if (definitions.contains(normalize(label))) {
            return;
        }
        var reference = REFERENCE.matcher(label.replace("\\[\\]", "[]"));
        if (!reference.matches() || (reference.group("type") == null && reference.group("member") == null)) {
            return;
        }
        var types = new ArrayList<String>();
        if (reference.group("type") != null) {
            types.add(reference.group("type"));
        }
        if (reference.group("parameters") != null) {
            types.addAll(List.of(reference.group("parameters").split(",")));
        }
        for (var type : types) {
            var firstName = FIRST_NAME.matcher(type.strip());
            if (firstName.lookingAt()) {
                names.remove(firstName.group());
            }
        }
    }
}
