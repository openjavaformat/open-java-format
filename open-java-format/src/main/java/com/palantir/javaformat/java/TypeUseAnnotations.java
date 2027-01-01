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
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreeScanner;
import com.sun.tools.javac.code.Flags;
import com.sun.tools.javac.tree.JCTree.JCCompilationUnit;
import com.sun.tools.javac.tree.JCTree.JCVariableDecl;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * The annotations of a compilation unit that say something about a type, such as JSpecify's {@code @Nullable}. Some,
 * such as JetBrains', say it about the method or variable declared with the type as well. They are all laid out as part
 * of the type: next to it, after the modifiers, and on its line.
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

    /**
     * The known annotations that apply to methods too. The Eclipse compiler takes one before the type parameters of a
     * method for the method's, and one after them for the type's only, or for an error if it does not apply to types,
     * as JetBrains' did not in their early versions. These therefore do not pass the type parameters.
     */
    private static final Set<String> APPLY_TO_METHODS_TOO =
            Set.of("org.jetbrains.annotations.NotNull", "org.jetbrains.annotations.Nullable");

    private final JCCompilationUnit unit;
    private final String text;
    /**
     * The known annotations by what they are called in this file: their qualified names, and the simple names it
     * imports.
     */
    private final Map<String, String> names;

    /** The type-use annotations of {@code unit}, the tree of {@code text}. */
    TypeUseAnnotations(JCCompilationUnit unit, String text) {
        this.unit = unit;
        this.text = text;
        this.names = namesIn(unit);
    }

    /** Whether {@code text} may use a known annotation: if not, there is no need to parse it to find them. */
    static boolean mayOccurIn(String text) {
        return KNOWN.stream().anyMatch(name -> text.contains(packageName(name)));
    }

    /**
     * The annotations with only whitespace, or others of them, between them and the type they annotate, or the type
     * parameters they do not pass.
     */
    Set<AnnotationTree> besideTheirTypes() {
        var beside = new HashSet<AnnotationTree>();

        for (var declaration : declarations()) {
            beside.addAll(besideType(declaration));
        }

        return beside;
    }

    /**
     * The replacements that move each annotation that modifiers, other annotations or type parameters separate from its
     * type next to it: {@code @Nullable public String} becomes {@code public @Nullable String}. One that
     * {@linkplain #APPLY_TO_METHODS_TOO applies to methods too} moves only up to the type parameters. The whitespace
     * after an annotation moves with it, so that a replacement has the length of what it replaces, and everything
     * outside of the replacements keeps its position.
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
        var end = beside.isEmpty() ? declaration.target() : getStartPosition(beside.get(0));
        var moving = declaration
                .annotations()
                .subList(0, declaration.annotations().size() - beside.size())
                .stream()
                .filter(annotation -> isTypeUse(annotation) && !isBeforeComment(annotation))
                .toList();
        if (moving.isEmpty()) {
            return;
        }

        var start = getStartPosition(moving.get(0));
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
        var before = start == 0 ? "" : text.substring(start - 1, start);
        for (var piece : pieces) {
            if (piece.isEmpty()) {
                continue;
            }
            if (joinsWords(before, piece)) {
                return true;
            }
            before = piece;
        }
        return joinsWords(before, text.substring(end, end + 1));
    }

    private static boolean joinsWords(String before, String after) {
        return !before.isEmpty()
                && Character.isJavaIdentifierPart(before.charAt(before.length() - 1))
                && Character.isJavaIdentifierPart(after.charAt(0));
    }

    private int skipWhitespace(int position) {
        while (Character.isWhitespace(text.charAt(position))) {
            position++;
        }
        return position;
    }

    /** The last annotations of {@code declaration} that are type-use ones, with only whitespace up to the target. */
    private List<? extends AnnotationTree> besideType(TypedDeclaration declaration) {
        var annotations = declaration.annotations();
        var first = annotations.size();
        var next = declaration.target();

        while (first > 0
                && isTypeUse(annotations.get(first - 1))
                && skipWhitespace(getEndPosition(annotations.get(first - 1), unit)) == next) {
            first--;
            next = getStartPosition(annotations.get(first));
        }

        return annotations.subList(first, annotations.size());
    }

    private boolean isTypeUse(AnnotationTree annotation) {
        return names.containsKey(annotation.getAnnotationType().toString());
    }

    private boolean appliesToMethodsToo(AnnotationTree annotation) {
        var name = names.get(annotation.getAnnotationType().toString());
        return name != null && APPLY_TO_METHODS_TOO.contains(name);
    }

    /**
     * Annotations among the modifiers of a method or variable, and the position the type-use ones belong before: the
     * start of the type, or of the type parameters.
     */
    private record TypedDeclaration(List<? extends AnnotationTree> annotations, int target) {}

    private List<TypedDeclaration> declarations() {
        var declarations = new ArrayList<TypedDeclaration>();

        new TreeScanner<Void, Void>() {
            @Override
            public Void visitMethod(MethodTree method, Void unused) {
                if (method.getTypeParameters().isEmpty()) {
                    add(method.getModifiers().getAnnotations(), method.getReturnType());
                } else if (!isTopLevel(method)) {
                    // javac rejects an annotation after the type parameters of a top-level method: it reads it twice.
                    addGeneric(method);
                }
                return super.visitMethod(method, null);
            }

            private void addGeneric(MethodTree method) {
                var annotations = method.getModifiers().getAnnotations();
                var firstParameter = getStartPosition(method.getTypeParameters().get(0));
                var before = annotations.stream()
                        .filter(annotation -> getStartPosition(annotation) < firstParameter)
                        .toList();

                if (before.stream().noneMatch(annotation -> appliesToMethodsToo(annotation))) {
                    add(annotations, method.getReturnType());
                    return;
                }

                // The modifiers end before the type parameters. What is in between, if anything, is a comment.
                var target = skipWhitespace(getEndPosition(method.getModifiers(), unit));
                if (text.charAt(target) == '<') {
                    declarations.add(new TypedDeclaration(before, target));
                }
                add(annotations.subList(before.size(), annotations.size()), method.getReturnType());
            }

            @Override
            public Void visitVariable(VariableTree variable, Void unused) {
                // The type of an enum constant is not in the source.
                if ((((JCVariableDecl) variable).mods.flags & Flags.ENUM) == 0) {
                    add(variable.getModifiers().getAnnotations(), variable.getType());
                }
                return super.visitVariable(variable, null);
            }

            @Override
            public Void visitAnnotation(AnnotationTree annotation, Void unused) {
                return null;
            }

            private void add(List<? extends AnnotationTree> annotations, @Nullable Tree type) {
                // A constructor has no type, and `var` is not one that can be annotated.
                if (type != null && !JavaInputAstVisitor.isVarType(type)) {
                    declarations.add(new TypedDeclaration(annotations, getStartPosition(type)));
                }
            }
        }.scan(unit, null);

        return declarations;
    }

    /** Whether {@code method} is outside of any class, in a compact source file. */
    private boolean isTopLevel(MethodTree method) {
        return unit.getTypeDecls().stream()
                .anyMatch(type -> JavaInputAstVisitor.isCompactSourceFile(type)
                        && ((ClassTree) type).getMembers().contains(method));
    }

    private static Map<String, String> namesIn(JCCompilationUnit unit) {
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

        var names = new HashMap<String, String>();
        for (var known : KNOWN) {
            names.put(known, known);
            // An import of one type shadows those that an import of a whole package brings in.
            var imported = importedTypes.get(simpleName(known));
            if (imported == null ? importedPackages.contains(packageName(known)) : imported.equals(known)) {
                names.put(simpleName(known), known);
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
