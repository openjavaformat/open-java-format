/*
 * (c) Copyright 2019 Palantir Technologies Inc. All rights reserved.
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

package com.palantir.javaformat.doc;

import com.google.common.collect.Iterables;
import com.palantir.javaformat.PartialInlineability;
import com.palantir.javaformat.doc.StartsWithBreakVisitor.Result;
import java.util.List;
import java.util.OptionalInt;
import org.jspecify.annotations.Nullable;

/** Count the width of code we definitely want to try fitting on a single line. */
class CountWidthUntilBreakVisitor implements DocVisitor<Float> {
    private final int availableWidth;
    private final int maxWidth;
    private final @Nullable State stateOnOwnLine;

    /**
     * @param availableWidth the max width we will accept a suffix can take before ignoring it / trying to split it
     *     anyway.
     */
    public CountWidthUntilBreakVisitor(int availableWidth) {
        this.availableWidth = availableWidth;
        this.maxWidth = 0;
        this.stateOnOwnLine = null;
    }

    /**
     * Also counts the arguments of a prefix that ends in a method call, when they would fit on the line where the
     * level goes if it is not inlined.
     *
     * @param availableWidth the max width we will accept a suffix can take before ignoring it / trying to split it
     *     anyway.
     * @param maxWidth the column limit.
     * @param stateOnOwnLine the state where the level starts if it is not inlined.
     */
    public CountWidthUntilBreakVisitor(int availableWidth, int maxWidth, State stateOnOwnLine) {
        this.availableWidth = availableWidth;
        this.maxWidth = maxWidth;
        this.stateOnOwnLine = stateOnOwnLine;
    }

    @Override
    public Float visitSpace(NonBreakingSpace doc) {
        return doc.getWidth();
    }

    @Override
    public Float visitComment(Comment doc) {
        return doc.getWidth();
    }

    @Override
    public Float visitToken(Token doc) {
        return doc.getWidth();
    }

    @Override
    public Float visitBreak(Break doc) {
        return doc.getWidth();
    }

    @Override
    public Float visitLevel(Level level) {
        if (level.partialInlineability() == PartialInlineability.IF_FIRST_LEVEL_FITS) {
            List<Doc> docs = level.getDocs();
            float prefixWidth = docs.get(0).getWidth();
            // When more of this level follows, the prefix runs up to its next break. The first level of a method chain
            // whose prefix ends in a call, such as `Foo.builder(arg)` in `Foo.builder(arg).bar()`, stops at the method
            // name, and inlining it without the arguments that come after it breaks inside them (issue #334). Arguments
            // that end the level, as in `Foo.of(arg)`, are the part that is meant to break, so they don't count.
            int nextBreak = Iterables.indexOf(docs, doc -> doc instanceof Break);
            // Arguments that would not fit on the level's own line either, its column limit included, break wherever
            // the prefix goes, and then only the first level must fit.
            if (stateOnOwnLine != null && nextBreak > 0) {
                List<Doc> prefixWithArguments = docs.subList(0, nextBreak);
                if (level.fitsOnOneLine(maxWidth, stateOnOwnLine, prefixWithArguments)) {
                    return Level.getWidth(prefixWithArguments);
                }
            }
            // If this prefix wouldn't fit on a new line (within the availableWidth), then don't
            // consider it at all, because there's no point, it would always be broken.
            if (prefixWidth <= availableWidth) {
                return prefixWidth;
            }
        }
        // Otherwise, try to drill down into the first level that's not empty.
        OptionalInt found = getFirstNonEmptyLevel(level.getDocs());
        if (found.isPresent()) {
            return visit(level.getDocs().get(found.getAsInt()));
        }
        // Level starts with tokens directly (e.g. method reference qualifier) — sum doc widths up to the first break.
        return level.getDocs().stream()
                .takeWhile(doc -> !(doc instanceof Break))
                .map(Doc::getWidth)
                .reduce(0f, Float::sum);
    }

    /**
     * Gets the index of the first {@link Level} that is not empty. If other kinds of {@link Doc}s are encountered,
     * returns {@link OptionalInt#empty}.
     */
    private static OptionalInt getFirstNonEmptyLevel(List<Doc> docs) {
        int idx = 0;
        for (Doc doc : docs) {
            if (!(doc instanceof Level)) {
                break;
            }
            if (StartsWithBreakVisitor.INSTANCE.visit(doc) != Result.EMPTY) {
                return OptionalInt.of(idx);
            }
            idx++;
        }
        return OptionalInt.empty();
    }
}
