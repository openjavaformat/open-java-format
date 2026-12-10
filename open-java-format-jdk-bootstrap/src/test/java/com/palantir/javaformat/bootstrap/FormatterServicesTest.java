/*
 * (c) Copyright 2021 Palantir Technologies Inc. All rights reserved.
 *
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

package com.palantir.javaformat.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.common.base.Preconditions;
import com.google.common.base.Splitter;
import com.google.common.collect.Range;
import com.palantir.javaformat.Utils;
import com.palantir.javaformat.java.FormatterException;
import com.palantir.javaformat.java.FormatterService;
import com.palantir.javaformat.java.FormatterServiceImpl;
import com.palantir.javaformat.java.Replacement;
import java.io.File;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

final class FormatterServicesTest {

    @ParameterizedTest
    @MethodSource("getFormatters")
    void can_format_file_with_replacement(FormatterService formatterService) throws FormatterException {
        String input = getTestResourceContent("format.input");
        String expectedOutput = getTestResourceContent("format.output");

        List<Replacement> replacements =
                formatterService.getFormatReplacements(input, List.of(Range.open(0, input.length())));

        assertThat(replacements).hasSize(1);
        assertThat(replacements.get(0).getReplacementString()).isEqualTo(expectedOutput);

        assertThat(Utils.applyReplacements(input, replacements)).isEqualTo(expectedOutput);
    }

    @ParameterizedTest
    @MethodSource("getFormatters")
    void can_format_full_file(FormatterService formatterService) throws FormatterException {
        String input = getTestResourceContent("format.input");
        String expectedOutput = getTestResourceContent("format.output");

        String formatted = formatterService.formatSourceReflowStringsAndFixImports(input);

        assertThat(formatted).isEqualTo(expectedOutput);
    }

    @ParameterizedTest
    @MethodSource("getFormatters")
    void fixes_only_the_imports(FormatterService formatterService) throws FormatterException {
        String input = getTestResourceContent("fix-imports.input");
        String expectedOutput = getTestResourceContent("fix-imports.output");

        assertThat(formatterService.fixImports(input)).isEqualTo(expectedOutput);
    }

    @ParameterizedTest
    @MethodSource("getFormatters")
    void can_format_large_input_file(FormatterService formatterService) throws FormatterException {
        String input = "class A {\n"
                + "  void f(){\n"
                + "    System.out.println(\"Test output\");\n".repeat(2000)
                + "  }\n"
                + "}\n";

        List<Replacement> replacements =
                formatterService.getFormatReplacements(input, List.of(Range.open(0, input.length())));

        assertThat(replacements).singleElement().satisfies(replacement -> {
            assertThat(replacement.getReplacementString()).startsWith("class A {\n    void f() {");
        });
    }

    @ParameterizedTest
    @MethodSource("getFormatters")
    void no_replacements_for_invalid_input(FormatterService formatterService) throws FormatterException {
        String input = """
                class Foo {

                /* hello*/
                public void main(     String    aaaa ) {
                    System.out.println("aaaaa"}; }
                }
            """;

        assertThat(formatterService.getFormatReplacements(input, List.of(Range.open(0, input.length()))))
                .isEmpty();
    }

    @ParameterizedTest
    @MethodSource("getFormattersAndTheInProcessOne")
    void reflows_the_long_string_of_the_range(FormatterService formatterService) throws FormatterException {
        String input = """
            class S {
                String outside = "Ut enim ad minim veniam, quis nostrud exercitation ullamco laboris nisi ut aliquip ex ea commodo consequat sed.";

                String changed = "Lorem ipsum dolor sit amet, consectetur adipiscing elit, sed do eiusmod tempor incididunt ut labore et dolore magna.";
            }
            """;
        String expectedOutput = """
            class S {
                String outside = "Ut enim ad minim veniam, quis nostrud exercitation ullamco laboris nisi ut aliquip ex ea commodo consequat sed.";

                String changed =
                        "Lorem ipsum dolor sit amet, consectetur adipiscing elit, sed do eiusmod tempor incididunt ut labore et"
                                + " dolore magna.";
            }
            """;
        int start = input.indexOf("    String changed");
        int end = input.indexOf('\n', start);

        List<Replacement> replacements =
                formatterService.getFormatReplacements(input, List.of(Range.closedOpen(start, end)));

        assertThat(Utils.applyReplacements(input, replacements)).isEqualTo(expectedOutput);
    }

    @ParameterizedTest
    @MethodSource("getFormatters")
    void leaves_out_the_empty_ranges(FormatterService formatterService) throws FormatterException {
        String input = """
            class A {
                int  a;
                int  b;
            }
            """;
        int a = input.indexOf("    int  a");
        int b = input.indexOf("    int  b");

        List<Replacement> replacements = formatterService.getFormatReplacements(
                input,
                List.of(
                        Range.closedOpen(a, input.indexOf('\n', a)),
                        Range.closedOpen(b, b),
                        Range.closedOpen(input.length(), input.length())));

        assertThat(Utils.applyReplacements(input, replacements)).isEqualTo("""
            class A {
                int a;
                int  b;
            }
            """);
    }

    @ParameterizedTest
    @MethodSource("getFormatters")
    void formats_nothing_without_a_range_that_is_not_empty(FormatterService formatterService)
            throws FormatterException {
        String input = "class A {  int  a;  }\n";

        assertThat(formatterService.getFormatReplacements(input, List.of(Range.closedOpen(10, 10))))
                .isEmpty();
        assertThat(formatterService.getFormatReplacements(input, List.of())).isEmpty();
    }

    // The native image writes the replacements with Jackson, which looks into the class of the list it writes, and
    // List.copyOf gives a list of one or two in a class of its own and every other in another one: #326.
    @ParameterizedTest
    @MethodSource("getFormattersAndTheInProcessOne")
    void formats_three_ranges_apart(FormatterService formatterService) throws FormatterException {
        String input = """
            class A {
                void a() {
                    int  a  =  1;
                }

                void b() {
                    int  b  =  2;
                }

                void c() {
                    int  c  =  3;
                }
            }
            """;
        List<Range<Integer>> ranges = Stream.of("int  a", "int  b", "int  c")
                .map(statement -> {
                    int start = input.indexOf(statement);
                    return Range.closedOpen(start, input.indexOf('\n', start));
                })
                .toList();

        List<Replacement> replacements = formatterService.getFormatReplacements(input, ranges);

        assertThat(replacements).hasSize(3);
        assertThat(Utils.applyReplacements(input, replacements)).isEqualTo("""
            class A {
                void a() {
                    int a = 1;
                }

                void b() {
                    int b = 2;
                }

                void c() {
                    int c = 3;
                }
            }
            """);
    }

    @ParameterizedTest
    @MethodSource("getFormattersAndTheInProcessOne")
    void no_replacements_for_a_range_of_whitespace(FormatterService formatterService) throws FormatterException {
        String input = "class A {\n    int a;\n}\n";
        int newline = input.indexOf('\n');

        assertThat(formatterService.getFormatReplacements(input, List.of(Range.closedOpen(newline, newline + 1))))
                .isEmpty();
    }

    private static Stream<FormatterService> getFormatters() {
        return Stream.of(
                new BootstrappingFormatterService(
                        javaBinPath(), Runtime.version().feature(), getClasspath()),
                new NativeImageFormatterService(Path.of(System.getenv("NATIVE_IMAGE_CLASSPATH"))));
    }

    // With the one that formats in this JVM, as formatDiff does without the native binary. On input that does not parse
    // it throws, where the other two return no replacements, so it is not among getFormatters.
    private static Stream<FormatterService> getFormattersAndTheInProcessOne() {
        return Stream.concat(Stream.of(new FormatterServiceImpl()), getFormatters());
    }

    private String getTestResourceContent(String resourceName) {
        try {
            URI resource = getClass().getClassLoader().getResource(resourceName).toURI();
            return Files.readString(Path.of(resource));
        } catch (Exception e) {
            throw new RuntimeException("Error reading resource: " + resourceName, e);
        }
    }

    static List<Path> getClasspath() {
        String classpath = System.getProperty("java.class.path");
        return Splitter.on(File.pathSeparatorChar)
                .trimResults()
                .omitEmptyStrings()
                .splitToStream(classpath)
                .map(Path::of)
                .toList();
    }

    static Path javaBinPath() {
        String javaHome = Preconditions.checkNotNull(System.getProperty("java.home"), "java.home property not set");
        return Path.of(javaHome).resolve("bin").resolve("java" + (isWindows() ? ".exe" : ""));
    }

    private static boolean isWindows() {
        return System.getProperty("os.name").toLowerCase(Locale.ROOT).startsWith("windows");
    }
}
