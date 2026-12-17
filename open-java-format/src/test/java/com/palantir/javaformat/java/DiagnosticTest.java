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

import static com.google.common.truth.Truth.assertThat;
import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

@Execution(ExecutionMode.CONCURRENT)
final class DiagnosticTest {
    @TempDir
    public Path testFolder;

    private Locale backupLocale;

    @BeforeEach
    void setUpLocale() throws Exception {
        backupLocale = Locale.getDefault();
        Locale.setDefault(Locale.ROOT);
    }

    @AfterEach
    void restoreLocale() throws Exception {
        Locale.setDefault(backupLocale);
    }

    @Test
    void parseError() throws Exception {
        String input = """
            public class InvalidSyntax {
              private static NumPrinter {
                public static void print(int n) {
                  System.out.printf("%d%n", n);
                }
              }

              public static void main(String[] args) {
                NumPrinter.print(args.length);
              }
            }\
            """;

        StringWriter stdout = new StringWriter();
        StringWriter stderr = new StringWriter();
        Main main = new Main(new PrintWriter(stdout, true), new PrintWriter(stderr, true), System.in);

        Path path = testFolder.resolve("InvalidSyntax.java");
        Files.write(path, input.getBytes(UTF_8));

        int result = main.format(path.toString());
        assertThat(stdout.toString()).isEmpty();
        assertThat(stderr.toString()).contains("InvalidSyntax.java:2:28: error: <identifier> expected");
        assertThat(result).isEqualTo(2);
    }

    @Test
    void lexError() throws Exception {
        String input = "\\uuuuuuuuuuuuuuuuuuuuuuuuuuuuuu00not-actually-a-unicode-escape-sequence";

        StringWriter stdout = new StringWriter();
        StringWriter stderr = new StringWriter();
        Main main = new Main(new PrintWriter(stdout, true), new PrintWriter(stderr, true), System.in);

        Path path = testFolder.resolve("InvalidSyntax.java");
        Files.write(path, input.getBytes(UTF_8));

        int result = main.format(path.toString());
        assertThat(stdout.toString()).isEmpty();
        assertThat(stderr.toString()).contains("error: illegal unicode escape");
        assertThat(result).isEqualTo(2);
    }

    @Test
    void oneFileParseError() throws Exception {
        String one = "class One {\n";
        String two = "class Two {}\n";

        StringWriter stdout = new StringWriter();
        StringWriter stderr = new StringWriter();
        Main main = new Main(new PrintWriter(stdout, true), new PrintWriter(stderr, true), System.in);

        Path pathOne = testFolder.resolve("One.java");
        Files.write(pathOne, one.getBytes(UTF_8));

        Path pathTwo = testFolder.resolve("Two.java");
        Files.write(pathTwo, two.getBytes(UTF_8));

        int result = main.format(pathOne.toString(), pathTwo.toString());
        assertThat(stdout.toString()).isEqualTo(two);
        assertThat(stderr.toString()).contains("One.java:1:12: error: reached end of file");
        assertThat(result).isEqualTo(2);
    }

    @Test
    void oneFileParseErrorReplace() throws Exception {
        String one = "class One {}}\n";
        String two = "class Two {\n}\n";

        StringWriter stdout = new StringWriter();
        StringWriter stderr = new StringWriter();
        Main main = new Main(new PrintWriter(stdout, true), new PrintWriter(stderr, true), System.in);

        Path pathOne = testFolder.resolve("One.java");
        Files.write(pathOne, one.getBytes(UTF_8));

        Path pathTwo = testFolder.resolve("Two.java");
        Files.write(pathTwo, two.getBytes(UTF_8));

        int result = main.format("-i", pathOne.toString(), pathTwo.toString());
        assertThat(stdout.toString()).isEmpty();
        assertThat(stderr.toString()).contains("One.java:1:13: error: class, interface");
        assertThat(result).isEqualTo(2);
        // don't edit files with parse errors
        assertThat(Files.readAllLines(pathOne, UTF_8)).containsExactly("class One {}}");
        assertThat(Files.readAllLines(pathTwo, UTF_8)).containsExactly("class Two {}");
    }

    @Test
    void parseError2() throws FormatterException, IOException, UsageException {
        String input = "class Foo { void f() {\n g() } }";

        Path path = testFolder.resolve("A.java");
        Files.write(path, input.getBytes(UTF_8));

        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();

        Main main = new Main(new PrintWriter(out, true), new PrintWriter(err, true), System.in);
        String[] args = {path.toString()};
        int exitCode = main.format(args);

        assertThat(exitCode).isEqualTo(2);
        assertThat(err.toString()).contains("A.java:2:5: error: ';' expected");
    }

    @Test
    void parseErrorStdin() throws FormatterException, IOException, UsageException {
        String input = "class Foo { void f() {\n g() } }";

        InputStream inStream = new ByteArrayInputStream(input.getBytes(UTF_8));
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();
        Main main = new Main(new PrintWriter(out, true), new PrintWriter(err, true), inStream);
        String[] args = {"-"};
        int exitCode = main.format(args);

        assertThat(exitCode).isEqualTo(2);
        assertThat(err.toString()).contains("<stdin>:2:5: error: ';' expected");
    }

    @Test
    void lexError2() throws FormatterException, IOException, UsageException {
        String input = "class Foo { void f() {\n g('foo'); } }";

        Path path = testFolder.resolve("A.java");
        Files.write(path, input.getBytes(UTF_8));

        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();

        Main main = new Main(new PrintWriter(out, true), new PrintWriter(err, true), System.in);
        String[] args = {path.toString()};
        int exitCode = main.format(args);

        assertThat(exitCode).isEqualTo(2);
        assertThat(err.toString()).contains("A.java:2:4: error: unclosed character literal");
    }

    @Test
    void lexErrorStdin() throws FormatterException, IOException, UsageException {
        String input = "class Foo { void f() {\n g('foo'); } }";
        InputStream inStream = new ByteArrayInputStream(input.getBytes(UTF_8));
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();
        Main main = new Main(new PrintWriter(out, true), new PrintWriter(err, true), inStream);
        String[] args = {"-"};
        int exitCode = main.format(args);

        assertThat(exitCode).isEqualTo(2);
        assertThat(err.toString()).contains("<stdin>:2:4: error: unclosed character literal");
    }

    @Test
    void unicodeEscapes() throws Exception {
        assertStdinError(
                "\\u0020class T {}\n",
                "<stdin>:1:1: error: Unicode escapes not allowed in whitespace or comment delimiters");
        assertStdinError(
                "class T { String s = \"x\"\\u000a; }\n",
                "<stdin>:1:25: error: Unicode escapes not allowed in whitespace or comment delimiters");
        assertStdinError(
                "class T {\r\\u002f\\u002f comment\r}\r",
                "<stdin>:2:1: error: Unicode escapes not allowed in whitespace or comment delimiters");
        assertStdinError("""
            class Foo {
              // \\u000D
            }
            """, "<stdin>:2:6: error: Unicode escapes not allowed in whitespace or comment delimiters");
        assertStdinError("""
            class Foo {\\u0020}
            """, "<stdin>:1:12: error: Unicode escapes not allowed in whitespace or comment delimiters");
        assertStdinError("""
            class Foo { \\u0020 }
            """, "<stdin>:1:13: error: Unicode escapes not allowed in whitespace");
        assertStdinError("""
            class Foo {
              \\u002f\\u002f comment
            }
            """, "<stdin>:2:3: error: Unicode escapes not allowed in whitespace or comment delimiters");
        assertStdinError("""
            class Foo {
              /* \\u221e *\\u002f
            }
            """, "<stdin>:2:14: error: Unicode escapes not allowed in whitespace or comment delimiters");
        assertStdinError(
                """
                class Foo {
                  int x = 1 \\u002b 2;
                }
                """,
                "<stdin>:2:13: error: Unicode escapes not allowed in identifiers, keywords, operators, or"
                        + " numeric literals");
        assertStdinError(
                """
                class Foo {
                  int x = 1\\u0030;
                }
                """,
                "<stdin>:2:12: error: Unicode escapes not allowed in identifiers, keywords, operators, or"
                        + " numeric literals");
        assertStdinError(
                """
                class Foo {
                  void f() {
                    getAndIncrement\\u200b("foo");
                  }
                }
                """,
                "<stdin>:3:20: error: Unicode escapes not allowed in identifiers, keywords, operators, or"
                        + " numeric literals");
        assertStdinError(
                """
                class Foo {
                  void f() {
                    f\\u006fo("bar");
                  }
                }
                """,
                "<stdin>:3:6: error: Unicode escapes not allowed in identifiers, keywords, operators, or"
                        + " numeric literals");
        assertStdinError(
                """
                class Foo {
                  \\u0069nt x = 1;
                }
                """,
                "<stdin>:2:3: error: Unicode escapes not allowed in identifiers, keywords, operators, or"
                        + " numeric literals");
        assertStdinError("""
            class Foo {
              String s = \\u0022hello\\u0022;
            }
            """, "<stdin>:2:14: error: Unicode escapes not allowed in string literal delimiters");
        assertStdinError("""
            class Foo {
              String s = "hello\\u0022;
            }
            """, "<stdin>:2:20: error: Unicode escapes not allowed in string literal delimiters");
        assertStdinError("""
            class Foo {
              char c = 'a\\u0027;
            }
            """, "<stdin>:2:14: error: Unicode escapes not allowed in character literal delimiters");
        assertStdinError("""
            class Foo {
              String s = \\u0022""
            hello
            \""";
            }
            """, "<stdin>:2:14: error: Unicode escapes not allowed in text block delimiters");
        assertStdinError("""
            class Foo {
              String s = \"""
            hello
            ""\\u0022;
            }
            """, "<stdin>:4:3: error: Unicode escapes not allowed in text block delimiters");
        assertStdinError("""
            class Foo {
              String s = \"""\\u000ahello\""";
            }
            """, "<stdin>:2:17: error: Unicode escapes not allowed in text block line terminators");
        assertStdinError("""
            class Foo {
              String s = \"""
              hello\\u000Aworld
              \""";
            }
            """, "<stdin>:3:8: error: Unicode escapes not allowed in text block line terminators");
        assertStdinError("""
            class Foo {
              String s = \"""
              hello\\uuu000dworld
              \""";
            }
            """, "<stdin>:3:8: error: Unicode escapes not allowed in text block line terminators");
        assertStdinError("""
            class Foo {
              String s = \"""
              hello\\\\\\u000aworld
              \""";
            }
            """, "<stdin>:3:10: error: Unicode escapes not allowed in text block line terminators");
        assertStdinError("""
            class Foo {
              String s = \"""
              hello\\u005c\\u000aworld
              \""";
            }
            """, "<stdin>:3:14: error: Unicode escapes not allowed in text block line terminators");
    }

    @Test
    void unicodeLineTerminatorsBetweenMarkdownComments() throws Exception {
        assertStdinError("""
            class T {
                int x; /// a\\u000a           /// b
                int y;
            }
            """, "<stdin>:2:17: error: Unicode escapes not allowed in whitespace or comment delimiters");
        assertStdinError("""
            class T {
                /// a\\u000a    /// b
                int y;
            }
            """, "<stdin>:2:10: error: Unicode escapes not allowed in whitespace or comment delimiters");
        assertStdinError("""
            class T {
                /// a\\u005c\\\\u000a    /// b
                int y;
            }
            """, "<stdin>:2:17: error: Unicode escapes not allowed in whitespace or comment delimiters");
    }

    @Test
    void reportsTheFirstEscapedLineTerminatorInAMarkdownRun() throws Exception {
        assertStdinError("""
            class T {
                /// \\u005C\\\\u000a    /// b\\u000d    /// c
                int y;
            }
            """, "<stdin>:2:16: error: Unicode escapes not allowed in whitespace or comment delimiters");
    }

    @Test
    void nonAsciiDigitsInMarkdownCommentsFollowJavacUnicodeTranslation() throws Exception {
        var input = """
            class T {
                /// a\\u０００a    /// b
                int y;
            }
            """;
        // Starting in JDK 28, javac rejects non-ASCII hex digits before the formatter sees a line break.
        assertStdinError(
                input,
                Runtime.version().feature() >= 28
                        ? "<stdin>:2:12: error: illegal unicode escape"
                        : "<stdin>:2:10: error: Unicode escapes not allowed in whitespace or comment delimiters");
    }

    @Test
    void escapedLfAfterLiteralCrBetweenMarkdownComments() throws Exception {
        var expected = "<stdin>:3:1: error: Unicode escapes not allowed in whitespace";
        assertStdinError("class T {\n    /// a\r\\u000a    /// b\n    int y;\n}\n", expected);
        assertStdinError("class T {\n    int x; /// a\r\\uu000A    /// b\n    int y;\n}\n", expected);
    }

    @Test
    void ignorableCharacters() throws Exception {
        assertStdinError("""
            class Foo {
              void f() {
                getAndIncrement\u200b("foo");
              }
            }
            """, "<stdin>:3:20: error: Ignorable characters not allowed in identifiers or keywords");
        assertStdinError("""
            class Foo {
              in\u200bt x = 1;
            }
            """, "<stdin>:2:5: error: Ignorable characters not allowed in identifiers or keywords");
    }

    private static void assertStdinError(String input, String expected) throws Exception {
        InputStream inStream = new ByteArrayInputStream(input.getBytes(UTF_8));
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();
        Main main = new Main(new PrintWriter(out, true), new PrintWriter(err, true), inStream);
        int exitCode = main.format("-");
        assertThat(exitCode).isEqualTo(2);
        assertThat(err.toString()).startsWith(expected + System.lineSeparator());
    }
}
