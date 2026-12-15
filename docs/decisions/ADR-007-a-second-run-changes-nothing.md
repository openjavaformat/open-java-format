# ADR-007: A second run of the formatter changes nothing

## Status
Accepted

## Date
2026-12-15

## Context

Formatting the 9340 files of nine JDK 21 modules (java.base, java.desktop, java.xml, jdk.compiler, java.net.http,
java.sql, jdk.httpserver, jdk.jfr, jdk.jshell) with 5667261c, then formatting its output again, changed 21 files in 26
places; a third run changed nothing. 21.1.4 changes the same 21 files (#343). A user sees it as a check that fails on
a file the same formatter has just written, or as output that depends on how many times a file was formatted.

`FormatterCasesTest` formats the after block of every case once more and expects no change, but no case had input of
these kinds. Each of the 26 places comes from a layout decision that reads the input, where the first run changes
what it reads:

- **String concatenation** (17 files, 19 places). `visitBinary` kept the line breaks of a concatenation with a string
  literal when it spanned more than two lines. A break after a `+` at the end of a line, as the JDK writes them, goes
  to the next `+`, and the break after the last `+` is lost. Three lines of input kept a single break and printed two
  lines, and the second run, which saw two lines, filled them anew.
- **Short items** (BigInteger, Curve). Operands of an operator chain, arguments of a call and elements of an array
  fill their lines when each is shorter than 10 columns, and the length was taken from the input, spaces and all:
  `slevel+1` was 8 columns and filled, the `slevel + 1` of the first run 10.
- **A javadoc comment after code on the same line** (OutputFormat, LambdaToMethod). It trailed the token before it,
  except after `;`, and got that token's indentation and blank lines: `case SUPER: /** super :: instMethod */` gave it
  the indentation of the `case`, `}   /** ... */ void set()` put the method's blank line after the comment. In the
  second run the comment was on a line of its own and went with what follows.

## Decision

The output of the formatter is a fixed point: formatting it again changes nothing. A layout decision may read the
input only through what the output keeps. The three rules that did not are changed:

| | Before | Now |
|---|---|---|
| String concatenation | keeps its line breaks when it spans more than two lines | keeps them when at least two of them remain, so the output has three lines or more, and the next run keeps them again |
| Short items | length in the input | length as the formatter prints the item on one line: its tokens, spaces, the flat text of its breaks, and its comments; a line comment or a line break makes it long, as it did before |
| Javadoc after code on its line | trails the token before it, except after `;` | goes with the next token, after every token |

The breaks between items are emitted before the items are measured: `OpsBuilder` sets their fill mode once the items
are, and puts the level that lets the elements of an annotation's array fill lines of their own around them then.

Measured on the 9340 files, against 5667261c and again against 7b636f4e, the base of the change, with the same counts:

| | Files |
|---|---|
| Second run on the output of the first | 0 |
| First run, compared with 5667261c | 31: the 21 its second run changed, laid out as that second run did, and 10 concatenations that kept a single break over three lines and now fill them |
| Run on the output of 5667261c | 21, byte for byte what 5667261c's own second run changes |
| The repository's 216 source files | as the base formats them |

## Alternatives Considered

### Keep the breaks of a concatenation from two lines of input on
- Pros: code that 5667261c formatted keeps its concatenations: of the 17 files, none changes.
- Cons: the first run differs from 5667261c in 115 files. Breaks go one `+` after where the input has them, and
  `+ // comment` over two lines gives `type⏎+ " " + name`. It reverses palantir-10, which reflows concatenations of two
  lines on purpose.
- Rejected: more change for every new user than the 17 files save those who upgrade.

### Break a concatenation where the input breaks, before or after the operator
- Pros: the breaks stay where the author put them.
- Cons: a line comment after a trailing `+` takes the operator to the next line with it (`"G{0,5}"⏎+ // Era`). The
  first run differs from 5667261c in 301 files, 384 with a single break kept, and the output of 5667261c in 47 and 32.
- Rejected: it needs a rule of its own for comments, and changes far more than the issue asks.

### Measure items in the input without whitespace
- Pros: the decision stays before the items are built, with no fill mode set afterwards.
- Cons: `slevel + 1` and `(r % 3 == 0)` become short: 16 files formatted by 5667261c change, and two cases with
  comments in their items (B20844369, B25372815).
- Rejected: formatted code would change where nothing was wrong.

### Keep a javadoc comment trailing, on the line of the code before it, as a block comment
- Pros: the comment stays where the author put it.
- Cons: a javadoc comment of several lines would start mid-line, and the javadoc formatter would lay it out from there.
- Rejected.

## Consequences

- Upgrading from 5667261c changes the 21 files of the JDK that its second run changed, and nothing else of what it
  formatted; formatting code for the first time differs in 31 files of the JDK.
- A layout decision that reads the input (line breaks, spacing, the place of a comment) has to read something the
  output keeps. A case whose input is laid out unlike the output checks it: `FormatterCasesTest` runs every case twice.
- For a change of layout, the second run on the JDK is a measure next to the first: zero files is the bar.
- The 17.X.X line keeps the old rules until the fix is ported there, and formats these places unlike 21.x until then.
