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

import com.google.common.collect.Range;
import com.palantir.javaformat.Utils;
import com.sun.tools.javac.util.Context;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Tests {@link TypeUseAnnotations}. How the annotations are laid out is in the cases of issue 382. */
@Execution(ExecutionMode.CONCURRENT)
final class TypeUseAnnotationsTest {

    private static final String IMPORTS =
            "import org.jspecify.annotations.NonNull; import org.jspecify.annotations.Nullable; ";

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
        @Nullable public String a;            | public @Nullable String a;
        @Nullable  public   String a;         | public   @Nullable  String a;
        @Nullable public static String a, b;  | public static @Nullable String a, b;
        static @Nullable public String a;     | static public @Nullable String a;
        @Nullable @Deprecated String a;       | @Deprecated @Nullable String a;
        @Nullable @Deprecated @NonNull int a; | @Deprecated @Nullable @NonNull int a;
        @Nullable public @NonNull String a;   | public @Nullable @NonNull String a;
        @Nullable() public String a;          | public @Nullable() String a;
        @Nullable()public String a;           | public @Nullable()String a;
        @Nullable public <T> T a() {}         | public <T> @Nullable T a() {}
        """)
    void movesNextToTheType(String member, String moved) throws FormatterException {
        assertMoved(IMPORTS + "class A { " + member + " }", IMPORTS + "class A { " + moved + " }");
    }

    /** Each of these would make one word of two if an annotation left its place, or came to the one before the type. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "public@Nullable static String a;",
                "public@Nullable @NonNull static String a;",
                "@Nullable@Deprecated String a;",
                "@Nullable<T> T a() {}"
            })
    void staysWhereMovingWouldJoinWords(String member) throws FormatterException {
        var source = IMPORTS + "class A { " + member + " }";

        assertMoved(source, source);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                // Next to the type already.
                "public @Nullable String a;",
                "@Nullable String a;",
                // The comment may be about the annotation.
                "@Nullable /* why */ public String a;",
                "@Nullable // why\n public String a;",
                // No type to move to.
                "@Nullable public A() {}",
                "@Nullable public class B {}",
                "void a() { @Nullable final var b = 1; }",
                "enum E { @Nullable @Deprecated B }",
                "@Deprecated public String a;"
            })
    void leavesOtherAnnotationsWhereTheyAre(String member) throws FormatterException {
        var source = IMPORTS + "class A { " + member + " }";

        assertMoved(source, source);
    }

    @Test
    void movesFromTheStartOfTheText() throws FormatterException {
        assertMoved(
                "@org.jspecify.annotations.Nullable static String a() {} void main() {}",
                "static @org.jspecify.annotations.Nullable String a() {} void main() {}");
    }

    /** javac does not accept an annotation after the type parameters of a method outside of any class. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "@Nullable public static <T> T a() {}",
                "static @Nullable <T> T a() {}",
                // Not valid, but it should fail as it does without the annotation: when the text is laid out.
                "static <T> @Nullable T a() {}"
            })
    void staysBeforeTheTypeParametersOfTopLevelMethods(String method) throws FormatterException {
        var source = IMPORTS + method + " void main() {}";

        assertMoved(source, source);
    }

    /** See {@link TypeUseAnnotationsInEcjTest} for the reason. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
        @NotNull public <T> T a() {}                       | public @NotNull <T> T a() {}
        @NotNull public static < T> T a() {}               | public static @NotNull < T> T a() {}
        @NotNull @Deprecated <T> T a() {}                  | @Deprecated @NotNull <T> T a() {}
        @NotNull public <@NotNull T> T a() {}              | public @NotNull <@NotNull T> T a() {}
        public @NotNull <T> T a() {}                       | public @NotNull <T> T a() {}
        @NotNull <T> T a() {}                              | @NotNull <T> T a() {}
        @NotNull<T> T a() {}                               | @NotNull<T> T a() {}
        public <T> @NotNull T a() {}                       | public <T> @NotNull T a() {}
        @NotNull public <T> @Nullable T a() {}             | public @NotNull <T> @Nullable T a() {}
        @NotNull public <T> @Nullable @Deprecated T a() {} | public @NotNull <T> @Deprecated @Nullable T a() {}
        @NonNull @NotNull public <T> T a() {}              | public @NonNull @NotNull <T> T a() {}
        @NonNull public <T> @NotNull T a() {}              | public <T> @NonNull @NotNull T a() {}
        @NotNull public /* < */ <T> T a() {}               | @NotNull public /* < */ <T> T a() {}
        """)
    void jetBrainsAnnotationsStopAtTheTypeParameters(String method, String moved) throws FormatterException {
        var imports = "import org.jetbrains.annotations.NotNull; " + IMPORTS;

        assertMoved(imports + "class A { " + method + " }", imports + "class A { " + moved + " }");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "org.checkerframework.checker.nullness.qual.NonNull",
                "org.checkerframework.checker.nullness.qual.Nullable",
                "org.jetbrains.annotations.NotNull",
                "org.jetbrains.annotations.Nullable",
                "org.jspecify.annotations.NonNull",
                "org.jspecify.annotations.Nullable"
            })
    void knowsAnnotationsByImportOrQualifiedName(String name) throws FormatterException {
        var packageName = name.substring(0, name.lastIndexOf('.'));
        var simpleName = name.substring(name.lastIndexOf('.') + 1);

        assertMoved(
                "import " + name + "; class A { @" + simpleName + " public String a; }",
                "import " + name + "; class A { public @" + simpleName + " String a; }");
        assertMoved(
                "import " + packageName + ".*; class A { @" + simpleName + " public String a; }",
                "import " + packageName + ".*; class A { public @" + simpleName + " String a; }");
        assertMoved("class A { @" + name + " public String a; }", "class A { public @" + name + " String a; }");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                // Not imported.
                "",
                "import org.jspecify.annotations.NonNull;",
                "import static org.jspecify.annotations.Nullable.*;",
                // An annotation of another library, which wins over the import of a package.
                "import javax.annotation.Nullable;",
                "import org.jspecify.annotations.*; import javax.annotation.Nullable;",
                // A static import can be one of a nested type.
                "import org.jspecify.annotations.*; import static com.acme.Outer.Nullable;"
            })
    void leavesAnnotationsOfTheSameNameFromElsewhere(String imports) throws FormatterException {
        var source = imports + " class A { @Nullable public String a; }";

        assertMoved(source, source);
    }

    /** Next to the import of a type, a static import of the same name can only be one of a method or a field. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "import org.jspecify.annotations.Nullable; import static com.acme.Outer.Nullable;",
                "import static com.acme.Outer.Nullable; import org.jspecify.annotations.Nullable;"
            })
    void knowsAnnotationsNextToAStaticImportOfTheirName(String imports) throws FormatterException {
        assertMoved(
                imports + " class A { @Nullable public String a; }",
                imports + " class A { public @Nullable String a; }");
    }

    @Test
    void mayOccurOnlyWithTheirPackages() {
        assertThat(TypeUseAnnotations.mayOccurIn("import org.jspecify.annotations.*;"))
                .isTrue();
        assertThat(TypeUseAnnotations.mayOccurIn("@org.checkerframework.checker.nullness.qual.NonNull String a;"))
                .isTrue();
        assertThat(TypeUseAnnotations.mayOccurIn("import javax.annotation.Nullable;"))
                .isFalse();
    }

    /** The annotations outside the range move too, but only in the text that the range's replacements are read from. */
    @Test
    void formatsOnlyTheRange() throws FormatterException {
        var source = """
            import org.jspecify.annotations.Nullable;

            class A {
              @Nullable public String   a;
              @Nullable
              public String   b;
              @Nullable public String   c;
            }
            """;
        var start = source.indexOf("String   b");

        assertThat(Formatter.create().formatSource(source, List.of(Range.closedOpen(start, start + 1))))
                .isEqualTo("""
                    import org.jspecify.annotations.Nullable;

                    class A {
                      @Nullable public String   a;
                      public @Nullable String b;
                      @Nullable public String   c;
                    }
                    """);
    }

    /** The modifiers have other positions once the annotation has moved, but a range that has them still does. */
    @ParameterizedTest
    @ValueSource(strings = {"@Nullable", "static public", "static", "public", "static public String   a;"})
    void formatsTheMemberOfARangeInWhatMoves(String range) throws FormatterException {
        var source = """
            import org.jspecify.annotations.Nullable;

            class A {
              @Nullable
              static public String   a;
            }
            """;
        var start = source.indexOf(range);

        assertThat(Formatter.create().formatSource(source, List.of(Range.closedOpen(start, start + range.length()))))
                .isEqualTo("""
                    import org.jspecify.annotations.Nullable;

                    class A {
                      public static @Nullable String a;
                    }
                    """);
    }

    private static void assertMoved(String source, String expected) throws FormatterException {
        var annotations = new TypeUseAnnotations(Formatter.parse(new Context(), source), source);

        assertThat(Utils.applyReplacements(source, annotations.movesNextToTheirTypes()))
                .isEqualTo(expected);
    }
}
