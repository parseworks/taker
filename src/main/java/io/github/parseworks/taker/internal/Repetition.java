/*
 * Copyright (c) 2026 jason bailey
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */

package io.github.parseworks.taker.internal;

import io.github.parseworks.taker.*;

import io.github.parseworks.taker.results.Match;
import io.github.parseworks.taker.results.NoMatch;
import io.github.parseworks.taker.results.PartialMatch;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Supplier;

/**
 * Internal helpers for repetition and folding.
 */
public final class Repetition {

    private Repetition() {
    }

    /**
     * Repeatedly applies a parser and collects the results into a list.
     *
     * @param <A> result type
     * @param parser the parser to repeat
     * @param min minimum number of repetitions
     * @param max maximum number of repetitions
     * @param until an optional terminator parser that stops repetition
     * @return a list parser
     */
    public static <A> Taker<List<A>> repeat(Taker<A> parser, int min, int max, Taker<?> until) {
        if (min < 0 || max < 0) {
            throw new IllegalArgumentException("The number of repetitions cannot be negative");
        }
        if (min > max) {
            throw new IllegalArgumentException("The minimum number of repetitions cannot be greater than the maximum");
        }
        return new Taker<>(in -> {
            List<A> buffer = new ArrayList<>();
            Input current = in;
            int count = 0;

            while (true) {
                if (until != null) {
                    Result<?> termRes = until.apply(current);
                    if (termRes.type() == ResultType.PARTIAL) {
                        return termRes.cast();
                    }
                    if (termRes.matches()) {
                        if (count < min) {
                            return new NoMatch<>(
                                current,
                                "expected at least " + min + " items (found only " + count + " before terminator)");
                        }
                        return new Match<>(Collections.unmodifiableList(buffer), termRes.input());
                    }
                }
                if (current.isEof() || count >= max) {
                    if (count >= min && until == null) {
                        return new Match<>(Collections.unmodifiableList(buffer), current);
                    }
                    String reason = current.isEof() ? "end of input reached" : "maximum repetitions reached";
                    return new NoMatch<>(current, min + " repetitions (" + reason + ")");
                }
                Result<A> res = parser.apply(current);
                if (!res.matches()) {
                    if (res.type() == ResultType.PARTIAL) {
                        return res.cast();
                    }
                    if (until != null) {
                        return res.cast();
                    }
                    if (count >= min) {
                        return new Match<>(Collections.unmodifiableList(buffer), current);
                    }
                    return new NoMatch<>(
                        current,
                        "at least " + min + " repetition(s)",
                        (NoMatch<?>) res
                    );
                }
                if (current.position() == res.input().position()) {
                    return new NoMatch<>(
                        current,
                        "parser to consume input during repetition"
                    );
                }
                buffer.add(res.value());
                current = res.input();
                count++;
            }
        });
    }

    /**
     * Repeatedly applies a parser separated by another parser and collects the
     * results into a list.
     *
     * @param <A> result type
     * @param <SEP> separator result type
     * @param parser the parser to repeat
     * @param sep the separator parser
     * @param min minimum number of repetitions
     * @return a list parser
     */
    public static <A, SEP> Taker<List<A>> separatedBy(Taker<A> parser, Taker<SEP> sep, int min) {
        Objects.requireNonNull(sep, "sep");
        return new Taker<>(in -> {
            List<A> values = new ArrayList<>();
            Result<A> first = parser.apply(in);
            if (!first.matches()) {
                if (first.type() == ResultType.PARTIAL) {
                    return first.cast();
                }
                if (min == 0) {
                    return new Match<>(Collections.emptyList(), in);
                }
                return first.cast();
            }

            values.add(first.value());
            Input current = first.input();

            while (true) {
                Result<SEP> sepResult = sep.apply(current);
                if (!sepResult.matches()) {
                    if (sepResult.type() == ResultType.PARTIAL) {
                        return sepResult.cast();
                    }
                    return new Match<>(Collections.unmodifiableList(values), current);
                }

                Result<A> next = parser.apply(sepResult.input());
                if (!next.matches()) {
                    if (next.type() == ResultType.PARTIAL) {
                        return next.cast();
                    }
                    int nextPos = next.input() != null ? next.input().position() : current.position();
                    if (nextPos > current.position() || sepResult.input().position() > current.position()) {
                        return new PartialMatch<>(next.input() != null ? next.input() : current, (Failure<A>) next).cast();
                    }
                    return new Match<>(Collections.unmodifiableList(values), current);
                }

                if (current.position() == next.input().position()) {
                    return new NoMatch<>(current, "separator and parser to consume input during separated repetition");
                }

                values.add(next.value());
                current = next.input();
            }
        });
    }

    /**
     * Repeatedly applies a parser and folds the results into an accumulator.
     *
     * @param <A> result type
     * @param <B> accumulator type
     * @param parser the parser to repeat
     * @param min minimum number of repetitions
     * @param identitySupplier supplier for the initial accumulator value
     * @param accumulator function to combine results
     * @return a folded parser
     */
    public static <A, B> Taker<B> foldRepeated(
        Taker<A> parser,
        int min,
        Supplier<? extends B> identitySupplier,
        BiFunction<? super B, ? super A, ? extends B> accumulator
    ) {
        Objects.requireNonNull(identitySupplier, "identitySupplier");
        Objects.requireNonNull(accumulator, "accumulator");
        return new Taker<>(in -> {
            B accumulated = identitySupplier.get();
            Input current = in;
            int count = 0;

            while (!current.isEof()) {
                Result<A> parsed = parser.apply(current);
                if (!parsed.matches()) {
                    if (parsed.type() == ResultType.PARTIAL) {
                        return parsed.cast();
                    }
                    if (count >= min) {
                        return new Match<>(accumulated, current);
                    }
                    return new NoMatch<>(current, "at least " + min + " repetition(s)", (Failure<?>) parsed);
                }
                if (current.position() == parsed.input().position()) {
                    return new NoMatch<>(current, "parser to consume input during folded repetition");
                }
                accumulated = accumulator.apply(accumulated, parsed.value());
                current = parsed.input();
                count++;
            }
            return count >= min
                ? new Match<>(accumulated, current)
                : new NoMatch<>(current, min + " repetitions (end of input reached)");
        });
    }

    /**
     * Repeatedly applies a parser separated by another parser and folds the
     * results into an accumulator.
     *
     * @param <A> result type
     * @param <SEP> separator result type
     * @param <B> accumulator type
     * @param parser the parser to repeat
     * @param sep the separator parser
     * @param min minimum number of repetitions
     * @param identitySupplier supplier for the initial accumulator value
     * @param accumulator function to combine results
     * @return a folded parser
     */
    public static <A, SEP, B> Taker<B> foldSeparatedBy(
        Taker<A> parser,
        Taker<SEP> sep,
        int min,
        Supplier<? extends B> identitySupplier,
        BiFunction<? super B, ? super A, ? extends B> accumulator
    ) {
        Objects.requireNonNull(sep, "sep");
        Objects.requireNonNull(identitySupplier, "identitySupplier");
        Objects.requireNonNull(accumulator, "accumulator");
        return new Taker<>(in -> {
            B accumulated = identitySupplier.get();
            Result<A> first = parser.apply(in);
            if (!first.matches()) {
                if (first.type() == ResultType.PARTIAL) {
                    return first.cast();
                }
                if (min == 0) {
                    return new Match<>(accumulated, in);
                }
                return first.cast();
            }

            accumulated = accumulator.apply(accumulated, first.value());
            Input current = first.input();

            while (true) {
                Result<SEP> sepResult = sep.apply(current);
                if (!sepResult.matches()) {
                    if (sepResult.type() == ResultType.PARTIAL) {
                        return sepResult.cast();
                    }
                    return new Match<>(accumulated, current);
                }

                Result<A> next = parser.apply(sepResult.input());
                if (!next.matches()) {
                    if (next.type() == ResultType.PARTIAL) {
                        return next.cast();
                    }
                    int nextPos = next.input() != null ? next.input().position() : current.position();
                    if (nextPos > current.position() || sepResult.input().position() > current.position()) {
                        return new PartialMatch<>(next.input() != null ? next.input() : current, (Failure<A>) next).cast();
                    }
                    return new Match<>(accumulated, current);
                }

                if (current.position() == next.input().position()) {
                    return new NoMatch<>(current, "separator and parser to consume input during folded separated repetition");
                }

                accumulated = accumulator.apply(accumulated, next.value());
                current = next.input();
            }
        });
    }
}
