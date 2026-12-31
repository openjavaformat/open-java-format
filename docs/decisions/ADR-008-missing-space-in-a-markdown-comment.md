# ADR-008: The missing space after `///` keeps the indentation of the comment

## Status
Accepted

## Date
2026-12-17

## Context

The formatter adds a missing blank after the slashes of a line comment: `//foo` becomes `// foo`. It used to do that
one line at a time, as google-java-format does. In a `///` Markdown doc comment (JEP 467) that changes what javadoc
shows (#348). javac reads a run of `///` lines as one comment and removes the indentation that all its lines with
text share, counting the blanks, tabs and form feeds after the three slashes. Only then does javadoc read the
Markdown. A blank added to some lines raises that shared indentation and moves every other line:

```java
///text
///
///    code();
```

became `/// text` with the code line unchanged. The code line was then three blanks in, a paragraph, not a code
block. A list item's second paragraph left the item, and a line of a fenced code block lost a leading blank. The
opposite also happens: a line can become code.

Two kinds of line must not get the blank:

- A line of four slashes or more belongs to the run. javac takes its first three slashes, so its text starts with a
  slash: `////foo` is `/foo` to javadoc. A blank after all its slashes changes that text, and a blank after the first
  three turns a row of slashes into `/// /////`. With such a line in the run, the shared indentation stays at none
  whatever the formatter does, so a blank added to the other lines moves them relative to it.
- The lines of a JBang script's header stay as written for JBang: the shell line `///usr/bin/env jbang "$0" "$@" ;
  exit $?`, which a shell runs, and the directives such as `//DEPS`. Only the shell line can be in a `///` run: the
  directives are `//` comments. javac reads the shell line as the first line of the run that follows it, at no
  indentation.

Formatting 600 generated `///` comments with the base, `17eacecc`, changed what JDK 25 javadoc shows for 90 of them.
For 240 generated runs that trail a field it changed 27.

## Decision

1. When a line of a run of `///` lines lacks the blank after its slashes, by the rule for `//` comments, every line
   of the run with text gets a blank right after its three slashes. A line that has one already gets a second.
   Javadoc then removes one blank more from every line and reads the same comment. A run in which no line lacks the
   blank stays as it is.
2. A run with a line of four slashes or more stays as written (variant C below).
3. A comment of four-slash lines only is formatted as ordinary line comments, as before: each line gets the blank
   after all its slashes, and its tabs become blanks as those of a `//` comment do (#395). The lines of any other run
   keep their tabs, which javadoc reads as indentation.
4. A line of a JBang script's header is not Markdown. It stays as written, it is no line of a run, and it takes no
   part in the shared indentation: the `///` lines after the shell line are a run of their own, spaced by rule 1. A
   first line of three slashes or more is the shell line only when its first word is a path to `env` and it passes on
   `$0` and `$@`: the shell line of a JBang script, `///usr/bin/env jbang "$0" "$@" ; exit $?`, and of one that the
   java launcher runs (JEP 330), `///usr/bin/env java --source 21 "$0" "$@" ; exit $?`. A first line such as
   `///I/O helpers.` is Markdown. A `//` first line is the shell line when its first word is a path, as before. Whether a line is code is still read as javadoc reads it, with the shell line. The
   price is deliberate: javac still reads the shell line with that run, at no indentation, so once the run gets its
   blank every line of it is one blank further in for javadoc. A line three blanks in becomes code, a code block
   shows one blank more at the start of its lines, and a code fence three blanks in is no longer a fence.
5. `//` comments keep the rule for a line on its own, IDE markers included (`//noinspection`, `//$NON-NLS-n$`).
6. A run is decided as a whole wherever its lines end up. This covers a trailing comment whose run goes on in lines
   outside its column, which are comments of their own: both when the comment is written flat and when the layout
   measures its first word. Formatting a range that touches a run formats the whole run.

The same input gives the same output on JDK 21 and JDK 25: before JDK 23 javac hands each `///` line over as a
comment of its own, and `MarkdownRuns` puts the runs together from the lines either way.

With the decision, the 600 standalone comments and the 240 trailing runs above render as their input does in JDK 25
javadoc. Their output is the same on JDK 21 and 25, and a second run changes nothing.

## Alternatives Considered

The variants for a run with a line of four slashes differ only there. Output of each, with what JDK 25 javadoc then
shows:

| Input | C (chosen) | D | A |
|---|---|---|---|
| `////////` / `///Header` / `////////` | as written | `///Header` becomes `/// Header` | `/// /////` / `/// Header` / `/// /////` |
| `/// text` / `////foo` | as written | `//// foo`: javadoc shows `/ foo` for `/foo` | `///  text` / `/// /foo` |
| `////////` / `///- item` / `///` / `///  para` | as written | `/// - item`: the paragraph leaves the list item | every line one blank more, javadoc unchanged |

### D: add the blank line by line in such a run, as before
- Pros: google-java-format's B38241237 keeps its expectation.
- Cons: javadoc changes, in the second and third rows.
- Rejected.

### A: give every line the blank, a line of four slashes too
- Pros: no line lacks the blank afterwards.
- Cons: rows of slashes come out as `/// /////`.
- Rejected.

### Keep the run after the JBang shell line as written, as a run with a line of four slashes
- Pros: javadoc shows the comment as before: no line after the shell line moves.
- Cons: the shell line is not Markdown, and the lines after it would never get the missing blank:
  `///Prints a greeting.` kept none.
- Rejected by the maintainer, who chose rule 4.

### Leave a run alone when it has lines indented by four blanks or more
- Pros: the smallest change; indented code stays code.
- Cons: smaller differences count too. A list item's continuation needs the indentation of the item's text, and a
  fenced code block keeps the blanks of its lines.
- Rejected.

## Consequences

- Two cases change their expected output. In google-java-format's B38241237 (LF, CR and CRLF), `///baz` next to
  `////` keeps no blank. In `jbang/keepsShellLineAndFormatsMarkdownLinesAfterIt` from #357, the lines after the shell
  line are a run that lacks a blank: `///Prints a greeting.` gets one, as before, and the next line, which had one
  already, now gets a second (`///  It is said ...`).
- A `///` comment written mostly with the blank but with one line without it gets a second blank on the other lines
  (`/// a` / `///b` becomes `///  a` / `/// b`). Javadoc shows the same text; the source shows the extra blank until
  the author takes it out on every line.
- `CommentsHelper` gives each comment its flat text, so the layout and `rewrite` read the same spacing.
  `MarkdownRuns.wholeRuns` widens the ranges of partial formatting (`--lines`, character ranges, the IDE plugins) to
  whole runs.
- The 17.X.X line keeps the line-by-line rule until the change is ported there, and formats these comments unlike
  21.x until then.
