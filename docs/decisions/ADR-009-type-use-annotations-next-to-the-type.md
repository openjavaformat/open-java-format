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
   does not change what an annotation applies to. javac writes the same class file for either place, except for the
   order of the annotations when one moves past another that the class file has too: `@Nullable @Other public String a`
   becomes `@Other public @Nullable String a`, and reflection then returns `@Other` first. The Eclipse compiler does the
   same, with one more exception, see 7.
3. The type-use annotations are a list in `TypeUseAnnotations`: `Nullable` and `NonNull` of JSpecify and of the Checker
   Framework, the list google-java-format has, and JetBrains' `Nullable` and `NotNull`. An annotation is recognized by
   its qualified name or by the imports of the file, those of a whole package included. Only annotations that apply to
   types belong on the list. JetBrains' apply to methods, fields and other variables too, so both sides of the modifiers
   are in use for them, and without the rule the layout depends on the side the author chose.
4. An annotation with a comment right after it stays where it is and keeps the former layout, since the comment may be
   about the annotation: `@Nullable // null until started`.
5. Where there is no type to move to, on classes, constructors and enum constants, nothing changes. `void` and `var`
   are treated as types: `@Nullable public void a()` becomes `public @Nullable void a()`, and `@Nullable final var a`
   becomes `final @Nullable var a`. Only JetBrains' annotations apply there, to the method or the variable itself, and
   they get the place they have in every other declaration.
6. A generic method outside of any class, in a compact source file, is left alone too: javac rejects
   `public static <T> @Nullable T a()` there, though it accepts it in a class. `TypeUseAnnotationsInJavacTest` expects
   this of javac and fails once it changes, which is when the exception can be reconsidered.
7. JetBrains' annotations pass the type parameters like the others: `@NotNull public <T> T a()` becomes
   `public <T> @NotNull T a()`. The Eclipse compiler, ecj, which Eclipse and the Java extension of VS Code use, does not
   take an annotation that applies to methods there as javac does. It rejects one that does not apply to types, as
   JetBrains' did not before they got `TYPE_USE`: version 13.0 of 2013, which the Kotlin standard library still brings,
   and the artifact annotations-java5. One that applies to both it takes for the type's only, and the method loses it.
   It therefore rejects that one too, in any version, if the type is written with a dot, `Map.Entry<T, T>` or
   `java.util.List<T>`, where an annotation of the type belongs after the last dot. This is a known limitation and not a
   reason for a second rule: ecj has an open issue for it,
   [eclipse.jdt.core#271](https://github.com/eclipse-jdt/eclipse.jdt.core/issues/271), and the code compiles with
   javac. It compiles with ecj too from version 15.0 of the annotations on, if the type is imported and written without
   a dot. That is needed rarely: of about 2,100 such methods in the four projects with JetBrains' annotations below, 10
   write the type with a dot, all in one file of jOOQ. `TypeUseAnnotationsInEcjTest` expects these behaviors of ecj and
   fails once they change, which is when this note and the one in the documentation can go. JSpecify's and the Checker
   Framework's annotations do not apply to methods, and ecj takes them in either place.

Moving keeps the length of the text, as sorting the modifiers does, because the replacements the formatter returns are
positions in the original input. The whitespace after the annotation therefore moves with it. Where that would join two
words, as in `@Nullable<T> T a()`, the annotation is left in place, and only a second run moves it, once the first one
has added the space. This is a known exception to ADR-007.

The formatter does not look for an annotation called `Nullable` that the file or its package declares, though such a
one hides JSpecify's when that is imported with the whole package, `import org.jspecify.annotations.*;`. The other
annotation then gets this layout too. Its meaning stays the same.

## Measurements

Before and after the change, with the base 46d0af73:

| Sources | Files | Files that change | Diff hunks |
|---|---|---|---|
| This repository, without the test data | 225 | 21 | 50 |
| Spring Framework (core, web, context), Spring Boot, Spring Data Commons, Guava, Caffeine, Vert.x | 5,298 | 384 | 829 |
| With JetBrains' annotations: jOOQ | 2,136 | 623 | 23,290 |
| With JetBrains' annotations: Sentry, Adventure API, Testcontainers | 809 | 235 | 929 |

A second run changes nothing, except for a blank line after removed imports in 8 files of jOOQ, where the base needs a
second run too. Code that the base formatted first comes out the same as code formatted directly, except for that line
and for blank lines in 31 files of the second row and 5 of the last: the base puts blank lines around a field that
takes two lines, and the formatter keeps the blank lines it finds between fields.

Where the authors of eight projects put the annotation in a declaration that has modifiers:

| Annotations | Before the modifiers | After them |
|---|---|---|
| JetBrains' (jOOQ, Sentry, Adventure API, Testcontainers) | 3,791 | 9,411 |
| JSR 305's (JDA, gRPC, Flink, Retrofit) | 5,502 | 62 |

## Alternatives Considered

### Only keep the annotation on the line of the type, without moving it
- Pros: what google-java-format does; the formatter changes whitespace only.
- Cons: the layout still depends on the modifiers, the other way around: `@Nullable public String a` keeps two lines,
  `@Nullable String b` takes one.
- Rejected.

### Leave JetBrains' annotations off the list
- Pros: nothing changes for code that has them on lines of their own. That is most of jOOQ.
- Cons: `@Nullable public String a` keeps two lines and `public @Nullable String b` takes one, the dependence on the
  modifiers that the rule removes for JSpecify's. Most code already has them next to the type.
- Rejected.

### Stop JetBrains' annotations at the type parameters
- Pros: `public @NotNull <T> T a()` compiles with every compiler and every version of the annotations.
- Cons: a second rule, which all code with these annotations would follow because of an old version of them and a rare
  way to write the type, in one compiler. The annotation is not next to its type, and the layout of a generic method
  depends on the library.
- Rejected, see decision 7.

### Add the annotations of JSR 305 to the list
- Pros: the same layout for every `@Nullable`.
- Cons: they apply to declarations and not to types. The move would not change their meaning, but nearly all code has
  them before the modifiers, and would change its layout against its own convention.
- Rejected.

### Let the user configure the list
- Pros: covers the type-use annotations of a project's own.
- Cons: the same code would be formatted differently from project to project, and every way to run the formatter
  (Gradle, Maven, the IDEs, the command line) would need the option.
- Rejected for now: the list can grow when a widely used annotation is missing.

## Consequences

- The output departs from palantir-java-format's for these six annotations. A project that uses them sees its
  signatures change once, on the upgrade.
- The formatter parses a file once more when an annotation in it moves; a file without the name of one of their
  libraries in its text, such as `jspecify`, is not searched for them.
- This repository's own sources keep the former layout until its build uses a release with this change.
- The 17.X.X line keeps the former layout until the change is ported there.
