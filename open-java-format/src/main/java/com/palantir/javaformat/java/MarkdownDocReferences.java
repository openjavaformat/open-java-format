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

import com.palantir.javaformat.Input;
import java.util.Set;

/**
 * The types that the {@code ///} comments of an input refer to, for {@link RemoveUnusedImports}: a link such as
 * {@code [Field]}, {@code [the field][Field]} or {@code [Map#put(Object, Field)]}, and a tag such as
 * {@code {@link Field}} or {@code @throws IOException}. javac reads them only from JDK 23 on, where a {@code ///}
 * comment is a doc comment; before, it is a line comment, and an import that only such a comment uses would go. So
 * they are read here, on every JDK, and the imports are the same on all of them, and in the native image.
 *
 * <p>For that, this reading has to keep every import that javac keeps, and it reads more than javac: every label in
 * brackets that is a reference to a program element, wherever it is, and the tags that name one. javac reads a link
 * with a CommonMark parser, which leaves out the code spans, the code blocks, the HTML blocks, the labels of the link
 * reference definitions and the text of inline links. Telling all of those apart as CommonMark does is a long tail, and
 * every case missed would keep an import on JDK 25 that JDK 21 removes. So a reference in one of them keeps its import
 * as well, on every JDK alike. Only an escaped bracket or tag, which CommonMark and javac take for text, is skipped.
 */
final class MarkdownDocReferences {

    private MarkdownDocReferences() {}

    /** Takes out of {@code names} each simple name that a {@code ///} comment among {@code toks} refers to. */
    static void removeReferencedNames(String text, Iterable<? extends Input.Tok> toks, Set<String> names) {
        for (var run : MarkdownRuns.of(text, toks)) {
            var content = new StringBuilder();
            for (var line : run) {
                content.append(
                                line.text(),
                                MarkdownLineBreaks.PREFIX.length(),
                                line.text().length())
                        .append('\n');
            }
            read(content.toString(), names);
        }
    }

    /**
     * Reads the references of {@code content}, the text of the lines of one comment after their slashes: the labels
     * in brackets, also where a label goes on to the next line, the inline tags, and the block tags at the start of a
     * line.
     */
    private static void read(String content, Set<String> names) {
        var lineStart = true;
        var i = 0;
        while (i < content.length()) {
            var c = content.charAt(i);
            if (c == '\n') {
                lineStart = true;
                i++;
            } else if (lineStart && Character.isWhitespace(c)) {
                i++;
            } else if (lineStart && c == '@') {
                lineStart = false;
                i = readBlockTag(content, i, names);
            } else {
                lineStart = false;
                if (c == '\\') {
                    // An escaped character is text, also a line break, after which a tag is not a block tag.
                    i += 2;
                } else if (c == '[') {
                    // The text of the label is read too: a tag in it, or a label in it, names a program element.
                    readLabel(content, i, names);
                    i++;
                } else if (content.startsWith("{@", i)) {
                    i = readInlineTag(content, i, names);
                } else {
                    i++;
                }
            }
        }
    }

    /**
     * Reads the label in brackets that starts at {@code start}, if it closes before another opening bracket, which
     * starts a label of its own.
     */
    private static void readLabel(String content, int start, Set<String> names) {
        var i = start + 1;
        while (i < content.length()) {
            var c = content.charAt(i);
            if (c == '\\') {
                i += 2;
            } else if (c == '[') {
                return;
            } else if (c == ']') {
                readReference(content.substring(start + 1, i), names);
                return;
            } else {
                i++;
            }
        }
    }

    /**
     * Reads the inline tag that starts at {@code start}, a brace and an at sign, if it names a program element:
     * {@code {@link}}, {@code {@linkplain}}, {@code {@value}}, after a format if it has one, and {@code {@inheritDoc}}.
     * Returns where to go on.
     */
    private static int readInlineTag(String content, int start, Set<String> names) {
        var nameEnd = wordEnd(content, start + 2);
        var name = content.substring(start + 2, nameEnd);
        if (!Set.of("link", "linkplain", "value", "inheritDoc").contains(name)) {
            return start + 2;
        }
        var reference = skipWhitespace(content, nameEnd);
        if (name.equals("value") && content.startsWith("%", reference)) {
            reference = skipWhitespace(content, wordEnd(content, reference));
        }
        var end = signatureEnd(content, reference);
        readReference(content.substring(reference, end), names);
        return end;
    }

    /**
     * Reads the block tag that starts at {@code start}, {@code @}, if it names a program element: {@code @see},
     * {@code @throws}, {@code @exception}, {@code @uses} and {@code @provides} with their first word, and
     * {@code @serialField} with its second. Returns where to go on.
     */
    private static int readBlockTag(String content, int start, Set<String> names) {
        var nameEnd = wordEnd(content, start + 1);
        var name = content.substring(start + 1, nameEnd);
        var reference = skipWhitespace(content, nameEnd);
        if (name.equals("serialField")) {
            reference = skipWhitespace(content, wordEnd(content, reference));
        } else if (!Set.of("see", "throws", "exception", "uses", "provides").contains(name)) {
            return nameEnd;
        }
        var end = signatureEnd(content, reference);
        readReference(content.substring(reference, end), names);
        return end;
    }

    /**
     * The end of the signature that starts at {@code start}, as javadoc finds it: at the first whitespace or closing
     * brace that is not in parentheses or angle brackets, which may hold the blanks of a parameter list.
     */
    private static int signatureEnd(String content, int start) {
        var depth = 0;
        var i = start;
        while (i < content.length()) {
            var c = content.charAt(i);
            if (c == '(' || c == '<') {
                depth++;
            } else if ((c == ')' || c == '>') && depth > 0) {
                // A closing bracket too many does not count, so that the signature still ends at the next blank.
                depth--;
            } else if (depth == 0 && (Character.isWhitespace(c) || c == '}')) {
                break;
            }
            i++;
        }
        return i;
    }

    /**
     * Takes out of {@code names} the first name of every type that {@code text} names, if it is a reference to a
     * program element: a qualified name, a member after {@code #} and the types in parentheses and angle brackets. A
     * blank, a punctuation mark or a bracket that is not closed outside of them makes it no reference, as in javac; a
     * reference that javac would not take is fine, since it only keeps an import.
     */
    private static void readReference(String text, Set<String> names) {
        var reference = text.strip();
        if (!isReference(reference)) {
            return;
        }
        var i = 0;
        while (i < reference.length()) {
            if (Character.isJavaIdentifierStart(reference.charAt(i))) {
                var end = i + 1;
                while (end < reference.length() && Character.isJavaIdentifierPart(reference.charAt(end))) {
                    end++;
                }
                // The first name of a qualified one, which is what an import declares; not the names after a dot.
                if (i == 0 || reference.charAt(i - 1) != '.') {
                    names.remove(reference.substring(i, end));
                }
                i = end;
            } else {
                i++;
            }
        }
    }

    /**
     * Whether {@code reference} reads as a reference to a program element: it starts with a name or {@code #}, and
     * outside parentheses and angle brackets, which must be closed, it holds only names, dots, {@code #}, a module's
     * slash and the brackets of an array. It does not end in a dot or {@code #}.
     */
    private static boolean isReference(String reference) {
        if (reference.isEmpty()
                || !(Character.isJavaIdentifierStart(reference.charAt(0)) || reference.charAt(0) == '#')
                || reference.endsWith(".")
                || reference.endsWith("#")) {
            return false;
        }
        var depth = 0;
        for (var i = 0; i < reference.length(); i++) {
            var c = reference.charAt(i);
            if (c == '(' || c == '<') {
                depth++;
            } else if (c == ')' || c == '>') {
                depth--;
                if (depth < 0) {
                    return false;
                }
            } else if (depth == 0 && !(Character.isJavaIdentifierPart(c) || ".#/[]\\".indexOf(c) >= 0)) {
                return false;
            }
        }
        return depth == 0;
    }

    private static int wordEnd(String content, int start) {
        var i = start;
        while (i < content.length() && !Character.isWhitespace(content.charAt(i)) && content.charAt(i) != '}') {
            i++;
        }
        return i;
    }

    private static int skipWhitespace(String content, int start) {
        var i = start;
        while (i < content.length() && Character.isWhitespace(content.charAt(i))) {
            i++;
        }
        return i;
    }
}
