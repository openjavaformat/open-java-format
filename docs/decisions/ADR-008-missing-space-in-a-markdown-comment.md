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

Two kinds of line in a run sit at no indentation and must not get the blank:

- A line of four slashes or more belongs to the run. javac takes its first three slashes, so its text starts with a
  slash: `////foo` is `/foo` to javadoc. A blank after all its slashes changes that text, and a blank after the first
  three turns a row of slashes into `/// /////`.
- The shell line of a JBang script, `///usr/bin/env jbang "$0" "$@" ; exit $?`, stays as written for the shell. javac
  reads it as the first line of the run that follows it.

With either line in the run, the shared indentation stays at none whatever the formatter does. So a blank added to
the other lines moves them relative to that line.

Formatting 600 generated `///` comments with the base, `17eacecc`, changed what JDK 25 javadoc shows for 90 of them.
For 240 generated runs that trail a field it changed 27.

## Decision

1. When a line of a run of `///` lines lacks the blank after its slashes, by the rule for `//` comments, every line
   of the run with text gets a blank right after its three slashes. A line that has one already gets a second.
   Javadoc then removes one blank more from every line and reads the same comment. A run in which no line lacks the
   blank stays as it is.
2. A run with a line of four slashes or more, or a run that starts with the JBang shell line, stays as written
   (variant C below).
3. A comment of four-slash lines only is formatted as ordinary line comments, as before: each line gets the blank
   after all its slashes.
4. `//` comments keep the rule for a line on its own, IDE markers included (`//noinspection`, `//$NON-NLS-n$`).
5. A run is decided as a whole wherever its lines end up. This covers a trailing comment whose run goes on in lines
   outside its column, which are comments of their own: both when the comment is written flat and when the layout
   measures its first word. Formatting a range that touches a run formats the whole run.

The same input gives the same output on JDK 21 and JDK 25: before JDK 23 javac hands each `///` line over as a
comment of its own, and `MarkdownRuns` puts the runs together from the lines either way.

With the decision, the 600 standalone comments and the 240 trailing runs above render as their input does in JDK 25
javadoc. Their output is the same on JDK 21 and 25, and a second run changes nothing.

## Alternatives Considered

The variants differ only in a run with a line that must stay as written. Output of each, with what JDK 25 javadoc
then shows:

| Input | C (chosen) | D | A |
|---|---|---|---|
| `////////` / `///Header` / `////////` | as written | `///Header` becomes `/// Header` | `/// /////` / `/// Header` / `/// /////` |
| `/// text` / `////foo` | as written | `//// foo`: javadoc shows `/ foo` for `/foo` | `///  text` / `/// /foo` |
| `////////` / `///- item` / `///` / `///  para` | as written | `/// - item`: the paragraph leaves the list item | every line one blank more, javadoc unchanged |
| shell line / `///Prints a greeting.` / `/// It is said…` | as written | `/// Prints a greeting.` | `/// Prints…` / `///  It is said…` |
| shell line / `///text` / `///` / `///   three` | as written | `/// text`, `three` stays text | `///    three`: `three` becomes code |

### D: add the blank line by line in such a run, as before
- Pros: no existing case changes. google-java-format's B38241237 and the JBang case of #357 keep their expectations.
- Cons: javadoc changes, in the second and third rows.
- Rejected.

### A: give every line the blank, a line of four slashes too
- Pros: no line lacks the blank afterwards.
- Cons: rows of slashes come out as `/// /////`. The shell line cannot move, so after it the other lines move
  relative to it, and `///   three` becomes code.
- Rejected.

### Leave a run alone when it has lines indented by four blanks or more
- Pros: the smallest change; indented code stays code.
- Cons: smaller differences count too. A list item's continuation needs the indentation of the item's text, and a
  fenced code block keeps the blanks of its lines.
- Rejected.

## Consequences

- Two cases change their expected output. In google-java-format's B38241237 (LF, CR and CRLF), `///baz` next to
  `////` keeps no blank. In `jbang/keepsShellLineAndFormatsMarkdownLinesAfterIt` from #357, `///Prints a greeting.`
  after the shell line keeps no blank.
- A `///` comment written mostly with the blank but with one line without it gets a second blank on the other lines
  (`/// a` / `///b` becomes `///  a` / `/// b`). Javadoc shows the same text; the source shows the extra blank until
  the author takes it out on every line.
- `CommentsHelper` gives each comment its flat text, so the layout and `rewrite` read the same spacing.
  `MarkdownRuns.wholeRuns` widens the ranges of partial formatting (`--lines`, character ranges, the IDE plugins) to
  whole runs.
- The 17.X.X line keeps the line-by-line rule until the change is ported there, and formats these comments unlike
  21.x until then.
