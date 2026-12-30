# ADR-009: Type-use annotations are formatted as part of the type

## Status
Accepted

## Date
2026-12-30

## Context

An annotation such as JSpecify's `@Nullable` says something about a type, not about the method or the field declared
with it. The formatter treated it like any other annotation (#382): on a line of its own before the first modifier,
and next to the type after one. The layout then depended on whether the member has a modifier:

```java
interface Foo {
    @Nullable
    String getBar();
}

record Bar(String bar) {
    public @Nullable String getBar() {
```

The syntax does not tell the two kinds of annotation apart: `@Nullable String getBar()` parses the same way as
`@Deprecated String getBar()`. What does is the `@Target` of the annotation, which the formatter does not see, because
it reads one source file without a classpath.

## Decision

1. A type-use annotation right before the type stays on its line: `@Nullable String getBar();`. The annotations of the
   declaration still get lines of their own above it.
2. A type-use annotation that modifiers, other annotations or type parameters separate from the type moves next to it:
   `@Nullable public String a` becomes `public @Nullable String a`, `@Nullable @Deprecated String a` has `@Deprecated`
   above `@Nullable String a`, and `@Nullable public <T> T a()` becomes `public <T> @Nullable T a()`. This holds for
   the return types of methods and for the types of fields, parameters, record components and local variables. Moving
   does not change the meaning: javac gives the annotation the same targets in either place.
3. The type-use annotations are a list in `TypeUseAnnotations`: `Nullable` and `NonNull` of JSpecify and of the Checker
   Framework, the list google-java-format has. An annotation is recognized by its qualified name or by the imports of
   the file, those of a whole package included. Only annotations that do not apply to methods, fields or other variables
   belong on the list: one that does is conventionally written with the declaration, on a line of its own.
4. An annotation with a comment right after it stays where it is and keeps the former layout, since the comment may be
   about the annotation: `@Nullable // null until started`.
5. Where there is no type to move to, on classes, constructors, enum constants and `var`, nothing changes.
6. A generic method outside of any class, in a compact source file, is left alone too: javac rejects
   `public static <T> @Nullable T a()` there, though it accepts it in a class.

Moving keeps the length of the text, as sorting the modifiers does, because the replacements the formatter returns are
positions in the original input. The whitespace after the annotation therefore moves with it. Where that would join two
words, as in `@Nullable<T> T a()`, the annotation is left in place, and only a second run moves it, once the first one
has added the space. This is a known exception to ADR-007.

The formatter does not look for an annotation called `Nullable` that the file or its package declares, though such a
one hides JSpecify's when that is imported with the whole package, `import org.jspecify.annotations.*;`. The other
annotation then gets this layout too. Its meaning stays the same.

## Measurements

Before and after the change, with the base c2571fd3:

| Sources | Files | Files that change | Places |
|---|---|---|---|
| This repository, without the test data | 225 | 21 | 50 |
| Spring Framework (core, web, context), Spring Boot, Spring Data Commons, Guava, Caffeine, Vert.x | 5,298 | 384 | 829 |

A second run changes nothing in either set. Code that the base formatted first comes out the same as code formatted
directly, except for blank lines in 31 files: the base puts blank lines around a field that takes two lines, and the
formatter keeps the blank lines it finds between fields.

## Alternatives Considered

### Only keep the annotation on the line of the type, without moving it
- Pros: what google-java-format does; the formatter changes whitespace only.
- Cons: the layout still depends on the modifiers, the other way around: `@Nullable public String a` keeps two lines,
  `@Nullable String b` takes one.
- Rejected.

### Add the annotations of JetBrains, JSR 305 and others to the list
- Pros: more code gets the layout.
- Cons: JetBrains' `@Nullable` also applies to methods, fields and parameters, and JSR 305's applies only to
  declarations. The move would not change their meaning, but they are conventionally written with the declaration, so
  much code would change its layout against its own convention.
- Rejected.

### Let the user configure the list
- Pros: covers the type-use annotations of a project's own.
- Cons: the same code would be formatted differently from project to project, and every way to run the formatter
  (Gradle, Maven, the IDEs, the command line) would need the option.
- Rejected for now: the list can grow when a widely used annotation is missing.

## Consequences

- The output departs from palantir-java-format's for these four annotations. A project that uses them sees its
  signatures change once, on the upgrade.
- The formatter parses a file once more when an annotation in it moves; a file without the packages of the known
  annotations in its text is not searched for them.
- This repository's own sources keep the former layout until its build uses a release with this change.
- The 17.X.X line keeps the former layout until the change is ported there.
