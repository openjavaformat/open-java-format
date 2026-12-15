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

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Optional.ofNullable;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.io.ByteStreams;
import com.palantir.javaformat.java.JavaFormatterOptions.Style;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.function.Function;

/** The main class for the Java formatter CLI. */
public final class Main {
    private static final int MAX_THREADS = 20;
    private static final String STDIN_FILENAME = "<stdin>";

    /** A file is not formatted, and {@code --set-exit-if-changed} was given. */
    private static final int EXIT_CHANGED = 1;

    /**
     * A file could not be read, parsed or written. This is not {@link #EXIT_CHANGED}, so that a caller can tell "not
     * formatted" from "could not format". It is also the exit code that makes an agent hook hand stderr to the model.
     */
    private static final int EXIT_ERROR = 2;

    static String versionString() {
        return "open-java-format: Version " + Main.class.getPackage().getImplementationVersion();
    }

    private final PrintWriter outWriter;
    private final PrintWriter errWriter;
    private final InputStream inStream;
    /** The JDK whose visitor lays out the code: the running one, unless a test names another. */
    private final int visitorVersion;

    public Main(PrintWriter outWriter, PrintWriter errWriter, InputStream inStream) {
        this(outWriter, errWriter, inStream, Formatter.getRuntimeVersion());
    }

    /** A command line that lays out the code with the visitor of JDK {@code visitorVersion}, see {@link Formatter}. */
    @VisibleForTesting
    Main(PrintWriter outWriter, PrintWriter errWriter, InputStream inStream, int visitorVersion) {
        this.outWriter = outWriter;
        this.errWriter = errWriter;
        this.inStream = inStream;
        this.visitorVersion = visitorVersion;
    }

    /**
     * The main method for the formatter, with some number of file names to format. We process several in parallel and
     * a single one on the calling thread, but we must be careful; if multiple file names refer to the same file (which
     * is hard to determine), we must serialize their updates.
     *
     * @param args the command-line arguments
     */
    public static void main(String[] args) {
        int result;
        PrintWriter out = new PrintWriter(new OutputStreamWriter(System.out, UTF_8));
        PrintWriter err = new PrintWriter(new OutputStreamWriter(System.err, UTF_8));
        try {
            Main formatter = new Main(out, err, System.in);
            result = formatter.format(args);
        } catch (UsageException e) {
            err.print(e.getMessage());
            // A removed or mistyped flag must not pass for a check that found nothing.
            result = e.isError() ? EXIT_ERROR : 0;
        } finally {
            err.flush();
            out.flush();
        }
        System.exit(result);
    }

    /**
     * The main entry point for the formatter, with some number of file names to format. We process several in
     * parallel and a single one on the calling thread, but we must be careful; if multiple file names refer to the same
     * file (which is hard to determine), we must serialize their update.
     *
     * @param args the command-line arguments
     */
    int format(String... args) throws UsageException {
        CommandLineOptions parameters = processArgs(args);

        if (parameters.version()) {
            errWriter.println(versionString());
            return 0;
        }

        if (parameters.help()) {
            throw new UsageException();
        }

        for (String flag : parameters.unsupportedFlags()) {
            errWriter.println("warning: flag \"" + flag + "\" is not supported, the style is always open-java-format;"
                    + " remove it from the command line to get rid of this message");
        }
        JavaFormatterOptions options =
                JavaFormatterOptions.builder().style(Style.OJF).build();

        if (parameters.stdin()) {
            return formatStdin(parameters, options);
        } else {
            return formatFiles(parameters, options);
        }
    }

    private int formatFiles(CommandLineOptions parameters, JavaFormatterOptions options) {
        var javaFiles = parameters.files().stream().filter(Main::isJavaFile).count();
        if (javaFiles <= 1) {
            // One file, as the pre-commit hook and the GitHub Action pass them: formatted on this thread, as standard
            // input is, with no pool to start and close.
            return formatFiles(parameters, options, Main::formatHere);
        }
        // Closing the pool ends its threads, so that a tool that runs Main in-process does not keep them. The close
        // waits for the submitted tasks, which formatFiles has already waited for.
        try (var executorService = Executors.newFixedThreadPool((int) Math.min(MAX_THREADS, javaFiles))) {
            return formatFiles(parameters, options, executorService::submit);
        }
    }

    /** Formats a file on this thread, and keeps what it returns or throws as a pool's {@link Future} does. */
    private static Future<String> formatHere(Callable<String> file) {
        var task = new FutureTask<>(file);
        task.run();
        return task;
    }

    private static boolean isJavaFile(String fileName) {
        return fileName.endsWith(".java");
    }

    /** submit: starts formatting a file, on a pool's thread or on this one. */
    private int formatFiles(
            CommandLineOptions parameters,
            JavaFormatterOptions options,
            Function<Callable<String>, Future<String>> submit) {
        Map<Path, String> inputs = new LinkedHashMap<>();
        Map<Path, Future<String>> results = new LinkedHashMap<>();
        boolean allOk = true;
        boolean anyChanged = false;

        for (String fileName : parameters.files()) {
            if (!isJavaFile(fileName)) {
                errWriter.println("Skipping non-Java file: " + fileName);
                continue;
            }
            Path path = Paths.get(fileName);
            String input;
            try {
                input = Files.readString(path);
                inputs.put(path, input);
                results.put(path, submit.apply(new FormatFileCallable(parameters, input, options, visitorVersion)));
            } catch (IOException e) {
                errWriter.println(fileName + ": could not read file: " + e.getMessage());
                allOk = false;
            }
        }

        for (var result : results.entrySet()) {
            Path path = result.getKey();
            String formatted;

            try {
                formatted = result.getValue().get();
            } catch (InterruptedException e) {
                errWriter.println(e.getMessage());
                allOk = false;
                continue;
            } catch (ExecutionException e) {
                var cause = e.getCause();

                if (cause instanceof FormatterException formatterException) {
                    for (FormatterDiagnostic diagnostic : formatterException.diagnostics()) {
                        errWriter.println(path + ":" + diagnostic);
                    }
                } else {
                    errWriter.println(path + ": error: "
                            + ofNullable(cause).map(Throwable::getMessage).orElse("null"));

                    ofNullable(cause).ifPresent(c -> c.printStackTrace(errWriter));
                }
                allOk = false;
                continue;
            }

            boolean changed = !formatted.equals(inputs.get(path));

            if (changed && parameters.setExitIfChanged()) {
                anyChanged = true;
            }
            if (parameters.inPlace()) {
                if (!changed) {
                    continue; // preserve original file
                }
                try {
                    Files.writeString(path, formatted);
                } catch (IOException e) {
                    errWriter.println(path + ": could not write file: " + e.getMessage());

                    allOk = false;
                }
            } else if (parameters.dryRun()) {
                if (changed) {
                    outWriter.println(path);
                }
            } else {
                outWriter.write(formatted);
            }
        }
        return exitCode(allOk, anyChanged);
    }

    private int formatStdin(CommandLineOptions parameters, JavaFormatterOptions options) {
        String input;
        try {
            input = new String(ByteStreams.toByteArray(inStream), UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        String stdinFilename = parameters.assumeFilename().orElse(STDIN_FILENAME);
        boolean ok = true;
        boolean anyChanged = false;
        try {
            String output = new FormatFileCallable(parameters, input, options, visitorVersion).call();
            boolean changed = !input.equals(output);
            if (changed && parameters.setExitIfChanged()) {
                anyChanged = true;
            }
            if (parameters.dryRun()) {
                if (changed) {
                    outWriter.println(stdinFilename);
                }
            } else {
                outWriter.write(output);
            }
        } catch (FormatterException e) {
            for (FormatterDiagnostic diagnostic : e.diagnostics()) {
                errWriter.println(stdinFilename + ":" + diagnostic);
            }
            ok = false;
            // TODO(cpovirk): Catch other types of exception (as we do in the formatFiles case).
        }
        return exitCode(ok, anyChanged);
    }

    /** An error wins over {@code --set-exit-if-changed}: the caller has to hear about the file that did not parse. */
    private static int exitCode(boolean allOk, boolean anyChanged) {
        if (!allOk) {
            return EXIT_ERROR;
        }
        return anyChanged ? EXIT_CHANGED : 0;
    }

    /** Parses and validates command-line flags. */
    static CommandLineOptions processArgs(String... args) throws UsageException {
        CommandLineOptions parameters;
        try {
            parameters = CommandLineOptionsParser.parse(Arrays.asList(args));
        } catch (IllegalArgumentException e) {
            throw new UsageException(Objects.requireNonNullElse(e.getMessage(), "null"));
        } catch (Throwable t) {
            t.printStackTrace();
            throw new UsageException(Objects.requireNonNullElse(t.getMessage(), "null"));
        }

        int filesToFormat = parameters.files().size();

        if (parameters.stdin()) {
            filesToFormat++;
        }

        if (parameters.inPlace() && parameters.files().isEmpty()) {
            throw UsageException.nothingToDo("in-place formatting was requested but no files were provided");
        }
        if (parameters.isSelection() && filesToFormat != 1) {
            throw new UsageException("partial formatting is only support for a single file");
        }
        if (parameters.offsets().size() != parameters.lengths().size()) {
            throw new UsageException("-offsets and -lengths flags must be provided in matching pairs");
        }
        if (filesToFormat <= 0 && !parameters.version() && !parameters.help()) {
            throw UsageException.nothingToDo("no files were provided");
        }
        if (parameters.stdin() && !parameters.files().isEmpty()) {
            throw new UsageException("cannot format from standard input and files simultaneously");
        }
        if (parameters.assumeFilename().isPresent() && !parameters.stdin()) {
            throw new UsageException("--assume-filename is only supported when formatting standard input");
        }
        if (parameters.dryRun() && parameters.inPlace()) {
            throw new UsageException("cannot use --dry-run and --replace at the same time");
        }

        return parameters;
    }
}
