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

Formatting a file twice should give the same result as formatting it once. A layout decision may depend on the input
only if the output preserves the information used to make it.

| Decision | Before | Now |
|---|---|---|
| String concatenation | Keep breaks if the input spans more than two lines | Keep breaks if at least two survive the move to the next operator |
| Short items | Measure the input including whitespace | Measure tokens, spaces, flat breaks and comments as printed. A forced break, a line comment or a multiline token or comment makes an item long |
| Javadoc after code | Attach to the previous token except after `;` | Attach to the next token |

A line comment after `+` or a comment on its own line before the next operand keeps the break there. Copying it
to the next operator can make a second run break the line again when the first run also wrapped at the column limit.
This keeps rows such as `"y*" + // Year` together in the JDK's date patterns and character conversion tables.

Joining adjacent literals can free enough space for another operand. Each round of `StringWrapper` ends by formatting
the changed ranges. If that brings more literals together, the next round joins them and formats the result. A final
join without formatting used to leave the next operand on the wrong line until the next run.

`OpsBuilder` sets the fill mode of the breaks between items after the visitor has emitted and measured the items.
It also gives the short elements of an annotation array their own level so they can fill lines together.

We compared the same 9340 JDK files with the base of this change, `7b636f4e`.

| Comparison | Files changed |
|---|---:|
| Second run on the output of the first | 0 |
| First run on JDK sources compared with the base | 60 |
| Run on files already formatted by the base | 21 |
| Difference between that upgrade and the base's own second run | 0 |
| First run on the repository's 216 Java source files compared with the base | 0 |

The 60 files include the 21 from the issue, ten more with a single surviving break and 29 more with comments after
`+`. The comment rule affects 30 files in total because `DateTimeFormatterBuilder` also appears in the original 21.
For that file the first run on the JDK sources and the upgrade produce different, stable layouts.

Against the earlier revision `5667261c` from the issue, the corresponding counts are 65 on the original sources and
22 on upgrade. The five additional first-run differences come from changes already in `7b636f4e`. Only one of those
also affects the upgrade. The base already inserts a blank line before a commented-out import in `FtpClientProvider`.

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

- Upgrading from `7b636f4e` changes the same 21 JDK files as running that version twice, byte for byte.
  Formatting the original JDK sources changes 60 files compared with that version.
- A layout decision that reads the input (line breaks, spacing, the place of a comment) has to read something the
  output keeps. A case whose input is laid out unlike the output checks it: `FormatterCasesTest` runs every case twice.
- For a change of layout, the second run on the JDK is a measure next to the first: zero files is the bar.
- The 17.X.X line keeps the old rules until the fix is ported there, and formats these places unlike 21.x until then.
