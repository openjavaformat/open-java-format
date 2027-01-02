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

import static com.palantir.javaformat.java.Trees.getEndPosition;
import static com.palantir.javaformat.java.Trees.getStartPosition;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ModifiersTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreeScanner;
import com.sun.tools.javac.code.Flags;
import com.sun.tools.javac.tree.JCTree.JCCompilationUnit;
import com.sun.tools.javac.tree.JCTree.JCVariableDecl;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The annotations of a compilation unit that say something about a type, such as JSpecify's {@code @Nullable}. Some,
 * such as JetBrains', say it about the method or variable declared with the type as well. They are all laid out as part
 * of the type: next to it, after the modifiers, and on its line. {@code void} and {@code var} count as types.
 *
 * <p>The syntax does not tell them from the annotations of the declaration, and the formatter does not see their
 * {@code @Target}. They are therefore {@linkplain #KNOWN a list of known annotations}, found through the imports of the
 * file.
 */
final class TypeUseAnnotations {

    /**
     * Annotations that apply to types. JetBrains' apply to methods, fields and other variables too, and are found on
     * either side of the modifiers: here they get one layout. One that does not apply to types, such as JSR 305's
     * {@code @Nullable}, does not belong here.
     */
    private static final List<String> KNOWN = List.of(
            "org.checkerframework.checker.nullness.qual.NonNull",
            "org.checkerframework.checker.nullness.qual.Nullable",
            "org.jetbrains.annotations.NotNull",
            "org.jetbrains.annotations.Nullable",
            "org.jspecify.annotations.NonNull",
            "org.jspecify.annotations.Nullable");

    /** The part of the name of each known annotation that names its library, such as {@code jspecify}. */
    private static final Set<String> LIBRARIES =
            KNOWN.stream().map(name -> name.split("\\.", 3)[1]).collect(Collectors.toUnmodifiableSet());

    private static final Pattern WHITESPACE_AND_COMMENTS =
            Pattern.compile("(?:\\s++|//[^\\n\\r]*+[\\n\\r]|/\\*(?s:.*?)\\*/)*+");

    private final JCCompilationUnit unit;
    private final String text;
    /** What the known annotations are called in this file: their qualified names, and the simple names it imports. */
    private final Set<String> names;

    /** The type-use annotations of {@code unit}, the tree of {@code text}. */
    TypeUseAnnotations(JCCompilationUnit unit, String text) {
        this.unit = unit;
        this.text = text;
        this.names = namesIn(unit);
    }

    /**
     * Whether {@code text} may use a known annotation: if not, there is no need to parse it to find them. Whitespace and
     * comments can separate the parts of a qualified name, so only the one that names the library is looked for.
     */
    static boolean mayOccurIn(String text) {
        return LIBRARIES.stream().anyMatch(text::contains);
    }

    /** The annotations with only whitespace, or others of them, between them and the type they annotate. */
    Set<AnnotationTree> besideTheirTypes() {
        var beside = new HashSet<AnnotationTree>();

        for (var declaration : declarations()) {
            beside.addAll(besideType(declaration));
        }

        return beside;
    }

    /**
     * The replacements that move each annotation that modifiers, other annotations or type parameters separate from its
     * type next to it: {@code @Nullable public String} becomes {@code public @Nullable String}. The whitespace after an
     * annotation moves with it, so that a replacement has the length of what it replaces, and everything outside of the
     * replacements keeps its position. A replacement begins with the first modifier, since the move brings those on both
     * sides of an annotation together, and they are only sorted if all of them are formatted.
     *
     * <p>An annotation with a comment right after it stays where it is, since the comment may be about it, and so does
     * one that the move would join to the word next to it, for want of whitespace.
     */
    Set<Replacement> movesNextToTheirTypes() {
        // A set, because the variables of one declaration, as in `@Nullable public String a, b`, share the annotations
        // and give the same replacement.
        var moves = new HashSet<Replacement>();
        for (var declaration : declarations()) {
            addMove(declaration, moves);
        }

        return moves;
    }

    private void addMove(TypedDeclaration declaration, Set<Replacement> moves) {
        var beside = besideType(declaration);
        var end = beside.isEmpty() ? declaration.typeStart() : getStartPosition(beside.get(0));
        var moving = declaration
                .annotations()
                .subList(0, declaration.annotations().size() - beside.size())
                .stream()
                .filter(annotation -> isTypeUse(annotation) && !isBeforeComment(annotation))
                .toList();
        if (moving.isEmpty()) {
            return;
        }

        var start = declaration.start();
        var pieces = new ArrayList<String>();
        var moved = new StringBuilder();
        var position = start;
        for (var annotation : moving) {
            pieces.add(text.substring(position, getStartPosition(annotation)));
            position = skipWhitespace(getEndPosition(annotation, unit));
            moved.append(text, getStartPosition(annotation), position);
        }
        pieces.add(text.substring(position, end));
        pieces.add(moved.toString());

        if (!joinsWords(start, pieces, end)) {
            moves.add(Replacement.create(start, end, String.join("", pieces)));
        }
    }

    private boolean isBeforeComment(AnnotationTree annotation) {
        var next = skipWhitespace(getEndPosition(annotation, unit));
        return text.startsWith("//", next) || text.startsWith("/*", next);
    }

    /** Whether two words become one when {@code pieces} replace the text between {@code start} and {@code end}. */
    private boolean joinsWords(int start, List<String> pieces, int end) {
        var before = start == 0 ? "" : text.substring(text.offsetByCodePoints(start, -1), start);
        for (var piece : pieces) {
            if (piece.isEmpty()) {
                continue;
            }
            if (joinsWords(before, piece)) {
                return true;
            }
            before = piece;
        }
        return joinsWords(before, text.substring(end, text.offsetByCodePoints(end, 1)));
    }

    private static boolean joinsWords(String before, String after) {
        return !before.isEmpty()
                && Character.isJavaIdentifierPart(before.codePointBefore(before.length()))
                && Character.isJavaIdentifierPart(after.codePointAt(0));
    }

    private int skipWhitespace(int position) {
        while (Character.isWhitespace(text.charAt(position))) {
            position++;
        }
        return position;
    }

    /** The last annotations of {@code declaration} that are type-use ones and have nothing but whitespace after them. */
    private List<? extends AnnotationTree> besideType(TypedDeclaration declaration) {
        var annotations = declaration.annotations();
        var first = annotations.size();
        var next = declaration.typeStart();

        while (first > 0
                && isTypeUse(annotations.get(first - 1))
                && skipWhitespace(getEndPosition(annotations.get(first - 1), unit)) == next) {
            first--;
            next = getStartPosition(annotations.get(first));
        }

        return annotations.subList(first, annotations.size());
    }

    private boolean isTypeUse(AnnotationTree annotation) {
        return names.contains(annotation.getAnnotationType().toString());
    }

    /** The annotations among the modifiers of a method or variable, and the positions these and its type start at. */
    private record TypedDeclaration(List<? extends AnnotationTree> annotations, int start, int typeStart) {}

    private List<TypedDeclaration> declarations() {
        var declarations = new ArrayList<TypedDeclaration>();

        new TreeScanner<Void, Void>() {
            @Override
            public Void visitMethod(MethodTree method, Void unused) {
                var type = method.getReturnType();
                // A constructor has no type. javac rejects an annotation after the type parameters of a top-level
                // method: it reads it twice.
                if (type != null && (method.getTypeParameters().isEmpty() || !isTopLevel(method))) {
                    add(method.getModifiers(), getStartPosition(type));
                }
                return super.visitMethod(method, null);
            }

            @Override
            public Void visitVariable(VariableTree variable, Void unused) {
                var modifiers = variable.getModifiers();
                // The type of an enum constant is not in the source.
                if (!modifiers.getAnnotations().isEmpty()
                        && (((JCVariableDecl) variable).mods.flags & Flags.ENUM) == 0) {
                    add(modifiers, typeStart(variable));
                }
                return super.visitVariable(variable, null);
            }

            // Goes along a chain of calls in a loop: visiting each call from the next one would overflow the stack.
            @Override
            public Void visitMethodInvocation(MethodInvocationTree call, Void unused) {
                ExpressionTree next = call;
                while (true) {
                    if (next instanceof MethodInvocationTree invocation) {
                        scan(invocation.getArguments(), null);
                        next = invocation.getMethodSelect();
                    } else if (next instanceof MemberSelectTree select) {
                        next = select.getExpression();
                    } else {
                        return scan(next, null);
                    }
                }
            }

            @Override
            public Void visitAnnotation(AnnotationTree annotation, Void unused) {
                return null;
            }

            private void add(ModifiersTree modifiers, int typeStart) {
                declarations.add(
                        new TypedDeclaration(modifiers.getAnnotations(), getStartPosition(modifiers), typeStart));
            }
        }.scan(unit, null);

        return declarations;
    }

    /**
     * The position of the type of {@code variable}, or of the {@code var} in its place. Before JDK-8268850 the tree has
     * nothing for {@code var}, so it is found as the first word after the modifiers. A comment that a unicode escape
     * ends is not skipped: the formatter rejects it later.
     */
    private int typeStart(VariableTree variable) {
        var type = variable.getType();
        if (type != null) {
            return getStartPosition(type);
        }

        var skipped = WHITESPACE_AND_COMMENTS
                .matcher(text)
                .region(getEndPosition(variable.getModifiers(), unit), ((JCVariableDecl) variable).pos);
        return skipped.lookingAt() ? skipped.end() : skipped.regionStart();
    }

    /** Whether {@code method} is outside of any class, in a compact source file. */
    private boolean isTopLevel(MethodTree method) {
        return unit.getTypeDecls().stream()
                .anyMatch(type -> JavaInputAstVisitor.isCompactSourceFile(type)
                        && ((ClassTree) type).getMembers().contains(method));
    }

    private static Set<String> namesIn(JCCompilationUnit unit) {
        var importedTypes = new HashMap<String, String>();
        var importedPackages = new HashSet<String>();
        for (ImportTree importTree : unit.getImports()) {
            var name = importTree.getQualifiedIdentifier().toString();
            if (name.endsWith(".*")) {
                importedPackages.add(packageName(name));
            } else if (importTree.isStatic()) {
                // Of a nested type perhaps, but if the name is imported as a type too, of a method or a field.
                importedTypes.putIfAbsent(simpleName(name), name);
            } else {
                importedTypes.put(simpleName(name), name);
            }
        }

        var names = new HashSet<>(KNOWN);
        for (var known : KNOWN) {
            // An import of one type shadows those that an import of a whole package brings in.
            var imported = importedTypes.get(simpleName(known));
            if (imported == null ? importedPackages.contains(packageName(known)) : imported.equals(known)) {
                names.add(simpleName(known));
            }
        }
        return names;
    }

    private static String packageName(String qualifiedName) {
        return qualifiedName.substring(0, qualifiedName.lastIndexOf('.'));
    }

    private static String simpleName(String qualifiedName) {
        return qualifiedName.substring(qualifiedName.lastIndexOf('.') + 1);
    }
}
