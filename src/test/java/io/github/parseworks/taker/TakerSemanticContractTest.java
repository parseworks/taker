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

package io.github.parseworks.taker;

import io.github.parseworks.taker.parsers.Chars;
import io.github.parseworks.taker.parsers.Combinators;
import io.github.parseworks.taker.parsers.Lexical;
import io.github.parseworks.taker.parsers.Numeric;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.function.BinaryOperator;
import java.util.concurrent.atomic.AtomicBoolean;

import static io.github.parseworks.taker.parsers.Chars.*;
import static io.github.parseworks.taker.parsers.Combinators.*;
import static io.github.parseworks.taker.parsers.Combinators.oneOf;
import static io.github.parseworks.taker.parsers.Lexical.string;
import static org.junit.jupiter.api.Assertions.*;

public class TakerSemanticContractTest {

    @Test
    void pureAlwaysSucceedsWithoutConsumingInput() {
        Result<String> result = pure("value").parse("abc");

        assertTrue(result.matches());
        assertEquals("value", result.value());
        assertEquals(0, result.input().position());
    }

    @Test
    void mapTransformsSuccessAndPreservesInputPosition() {
        Result<Integer> result = chr('a').map(c -> (int) c).parse("abc");

        assertTrue(result.matches());
        assertEquals('a', result.value());
        assertEquals(1, result.input().position());
    }

    @Test
    void mapDoesNotRunOnFailure() {
        AtomicBoolean mapperCalled = new AtomicBoolean(false);

        Result<Integer> result = chr('a').map(c -> {
            mapperCalled.set(true);
            return (int) c;
        }).parse("b");

        assertFalse(result.matches());
        assertFalse(mapperCalled.get());
    }

    @Test
    void locatedWrapsSuccessfulValueWithConsumedOffsets() {
        Result<Located<String>> result = Lexical.regex("[A-Za-z]+").located().parse(Input.of("name = value"));

        assertTrue(result.matches());
        assertEquals("name", result.value().value());
        assertEquals(0, result.value().start());
        assertEquals(4, result.value().end());
        assertEquals(4, result.value().length());
        assertEquals(4, result.input().position());
    }

    @Test
    void locatedUsesCurrentInputPositionAsStartOffset() {
        Input input = Input.of("let name").skip(4);

        Result<Located<String>> result = Chars.word.located().parse(input);

        assertTrue(result.matches());
        assertEquals("name", result.value().value());
        assertEquals(4, result.value().start());
        assertEquals(8, result.value().end());
        assertEquals(8, result.input().position());
    }

    @Test
    void locatedCoversWholeComposedParser() {
        Taker<String> keyValue = Chars.word
            .thenSkip(chr('='))
            .then(Chars.word)
            .map((key, value) -> key + ":" + value);

        Result<Located<String>> result = keyValue.located().parse("name=value;");

        assertTrue(result.matches());
        assertEquals("name:value", result.value().value());
        assertEquals(0, result.value().start());
        assertEquals(10, result.value().end());
        assertEquals(10, result.input().position());
    }

    @Test
    void locatedCanBeAppliedToSubParsersForAstStyleMapping() {
        Taker<String> spaces = takeWhile(c -> c == ' ').orElse("");
        Taker<Located<String>> identifier = Chars.word.located();
        Taker<List<Located<String>>> assignment = identifier
            .thenSkip(spaces)
            .thenSkip(chr('='))
            .thenSkip(spaces)
            .then(identifier)
            .map((left, right) -> List.of(left, right));

        Result<List<Located<String>>> result = assignment.parse("name = value");

        assertTrue(result.matches());
        assertEquals(new Located<>("name", 0, 4), result.value().get(0));
        assertEquals(new Located<>("value", 7, 12), result.value().get(1));
    }

    @Test
    void locatedPropagatesFailureWithoutChangingFailurePosition() {
        Result<Located<Character>> result = chr('a').located().parse("b");

        assertFalse(result.matches());
        assertEquals(ResultType.NO_MATCH, result.type());
        assertEquals(0, result.input().position());
    }

    @Test
    void locatedSupportsZeroWidthSuccessfulParsers() {
        Result<Located<String>> result = pure("empty").located().parse("abc");

        assertTrue(result.matches());
        assertEquals("empty", result.value().value());
        assertEquals(0, result.value().start());
        assertEquals(0, result.value().end());
        assertEquals(0, result.value().length());
        assertEquals(0, result.input().position());
    }

    @Test
    void flatMapChoosesNextParserFromPreviousValue() {
        Taker<String> parser = chr('3').map(Character::getNumericValue)
            .flatMap(n -> chr('a').repeat(n).map(TakerSemanticContractTest::join));

        Result<String> result = parser.parse("3aaa");

        assertTrue(result.matches());
        assertEquals("aaa", result.value());
        assertEquals(4, result.input().position());
    }

    @Test
    void flatMapPropagatesFirstParserFailureWithoutRunningFunction() {
        AtomicBoolean functionCalled = new AtomicBoolean(false);

        Result<Character> result = chr('a').flatMap(c -> {
            functionCalled.set(true);
            return chr('b');
        }).parse("x");

        assertFalse(result.matches());
        assertFalse(functionCalled.get());
    }

    @Test
    void thenSkipReturnsFirstValueAndConsumesBothParsers() {
        Result<Character> result = chr('a').thenSkip(chr('b')).parse("abc");

        assertTrue(result.matches());
        assertEquals('a', result.value());
        assertEquals(2, result.input().position());
    }

    @Test
    void skipThenReturnsSecondValueAndConsumesBothParsers() {
        Result<Character> result = chr('a').skipThen(chr('b')).parse("abc");

        assertTrue(result.matches());
        assertEquals('b', result.value());
        assertEquals(2, result.input().position());
    }

    @Test
    void choiceKeepsTheCommittedBranchAfterAnEarlierMiss() {
        var branch = commit(string("ab"));
        var expected = branch.parse("ax");
        var actual = string("z").or(branch).parse("ax");
        assertEquals(expected.diagnostics(), actual.diagnostics());
    }

    @Test
    void diagnosticWrappersKeepCommitment() {
        var branch = commit(string("ab"));
        assertAll(
            () -> assertEquals(ResultType.PARTIAL, branch.label("rule").or(string("ax")).parse("ax").type()),
            () -> assertEquals(ResultType.PARTIAL, branch.expecting("token").or(string("ax")).parse("ax").type())
        );
    }

    @Test
    void committingALabeledParserKeepsContextOutOfExpectations() {
        var diagnostics = commit(string("ab").label("rule")).parse("ax").diagnostics();
        assertEquals(List.of("rule"), diagnostics.contexts());
        assertFalse(diagnostics.expected().contains("rule"));
    }

    @Test
    void peekPropagatesCommittedLookaheadLikeOnlyIf() {
        var check = commit(string("ab"));
        var result = chr(':').peek(check).or(chr(':')).parse(":ax");
        assertEquals(ResultType.PARTIAL, result.type());
        assertEquals(2, result.input().position());
    }

    @Test
    void chainsPropagateCommittedFailuresInEveryPosition() {
        var value = commit(string("ab")).as(1);
        Taker<BinaryOperator<Integer>> op = commit(string("++")).as(Integer::sum);
        var chains = List.of(value.chainLeftZeroOrMore(op, 0), value.chainRightZeroOrMore(op, 0),
            value.chainLeftOneOrMore(op), value.chainRightOneOrMore(op));
        assertAll(chains.stream().map(chain -> () -> assertAll(
            () -> assertEquals(ResultType.PARTIAL, chain.parse("ax").type()),
            () -> assertEquals(ResultType.PARTIAL, chain.parse("ab+x").type()),
            () -> assertEquals(ResultType.PARTIAL, chain.parse("ab++ax").type())
        )));
    }

    @Test
    void sequenceFailureDoesNotBecomePartialUnlessCommitted() {
        Result<String> result = string("ab").thenSkip(chr('c')).parse("abx");

        assertFalse(result.matches());
        assertEquals(ResultType.NO_MATCH, result.type());
        assertEquals(2, result.input().position());
    }

    @Test
    void choiceBacktracksAfterNoMatchEvenWhenFailureReportsAdvancedPosition() {
        Taker<String> parser = string("ab").or(string("ac"));

        Result<String> result = parser.parse("ac");

        assertTrue(result.matches());
        assertEquals("ac", result.value());
        assertEquals(2, result.input().position());
    }

    @Test
    void choiceCanSelectEofBranchAtEndOfInput() {
        Taker<String> parser = oneOf(
            eof().as("end"),
            chr('a').as("letter")
        );

        Result<String> result = parser.parse("");

        assertTrue(result.matches());
        assertEquals("end", result.value());
        assertTrue(result.input().isEof());
    }

    @Test
    void choiceCombinesNoMatchFailuresWhenAllAlternativesFail() {
        Result<Character> result = oneOf(chr('a'), chr('b'), chr('c')).parse("x");

        assertFalse(result.matches());
        Failure<?> failure = (Failure<?>) result;
        assertNotNull(failure.combinedFailures());
        assertEquals(3, failure.combinedFailures().size());
    }

    @Test
    void choiceReportsOnlyFailuresAtFarthestPosition() {
        Taker<String> shallow = new Taker<>(input -> new io.github.parseworks.taker.results.NoMatch<>(input, "shallow"));
        Taker<String> deepA = string("abz").expecting("abz");
        Taker<String> deepB = string("aby").expecting("aby");

        Result<String> result = oneOf(shallow, deepA, deepB).parse("abx");

        assertFalse(result.matches());
        assertEquals(2, result.input().position());
        Failure<?> failure = (Failure<?>) result;
        assertNotNull(failure.combinedFailures());
        assertEquals(2, failure.combinedFailures().size());
        assertTrue(result.error().contains("expected abz"));
        assertTrue(result.error().contains("expected aby"));
        assertFalse(result.error().contains("expected shallow"));
    }

    @Test
    void committedFailureStopsLaterAlternatives() {
        Taker<String> parser = commit(string("ab")).or(string("ac"));

        Result<String> result = parser.parse("ac");

        assertFalse(result.matches());
        assertEquals(ResultType.PARTIAL, result.type());
    }

    @Test
    void commitOnlyConvertsFailuresThatAdvanceInput() {
        Result<Character> result = commit(chr('a')).parse("b");

        assertFalse(result.matches());
        assertEquals(ResultType.NO_MATCH, result.type());
        assertEquals(0, result.input().position());
    }

    @Test
    void parseAllRequiresEofAfterSuccess() {
        Result<Character> result = chr('a').parseAll("ab");

        assertFalse(result.matches());
        assertEquals(ResultType.PARTIAL, result.type());
        assertEquals(1, result.input().position());
    }

    @Test
    void parseAllowsTrailingInputAfterSuccess() {
        Result<Character> result = chr('a').parse("ab");

        assertTrue(result.matches());
        assertEquals('a', result.value());
        assertEquals(1, result.input().position());
    }

    @Test
    void optionalSucceedsWithoutConsumingInputOnFailure() {
        Result<Optional<Character>> result = chr('a').optional().parse("b");

        assertTrue(result.matches());
        assertEquals(Optional.empty(), result.value());
        assertEquals(0, result.input().position());
    }

    @Test
    void optionalWrapsNonNullSuccess() {
        Result<Optional<Character>> result = chr('a').optional().parse("abc");

        assertTrue(result.matches());
        assertEquals(Optional.of('a'), result.value());
        assertEquals(1, result.input().position());
    }

    @Test
    void optionalMapsNullSuccessToEmptyAndPreservesConsumption() {
        Taker<String> nullParser = chr('a').as(null);

        Result<Optional<String>> result = nullParser.optional().parse("abc");

        assertTrue(result.matches());
        assertEquals(Optional.empty(), result.value());
        assertEquals(1, result.input().position());
    }

    @Test
    void orElseSucceedsWithoutConsumingInputOnFailure() {
        Result<Character> result = chr('a').orElse('x').parse("b");

        assertTrue(result.matches());
        assertEquals('x', result.value());
        assertEquals(0, result.input().position());
    }

    @Test
    void repeatRejectsZeroWidthSuccessToPreventInfiniteLoops() {
        Result<List<Character>> result = pure('x').zeroOrMore().parse("abc");

        assertFalse(result.matches());
        assertEquals(0, result.input().position());
    }

    @Test
    void repeatReturnsUnmodifiableSuccessfulList() {
        Result<List<Character>> result = chr('a').oneOrMore().parse("aaa");

        assertTrue(result.matches());
        assertEquals(List.of('a', 'a', 'a'), result.value());
        assertThrows(UnsupportedOperationException.class, () -> result.value().add('a'));
    }

    @Test
    void foldedRepetitionStopsBeforeApplyingParserAtEof() {
        assertEquals(0, pure(1).foldZeroOrMore(0, Integer::sum).parseAll("").value());
        assertFalse(pure(1).foldOneOrMore(0, Integer::sum).parseAll("").matches());
    }

    @Test
    void foldZeroOrMoreAccumulatesWithoutRequiringMatches() {
        Result<Integer> result = chr(Character::isDigit)
            .foldZeroOrMore(0, (sum, digit) -> sum + Character.digit(digit, 10))
            .parse("123abc");

        assertTrue(result.matches());
        assertEquals(6, result.value());
        assertEquals(3, result.input().position());

        Result<Integer> empty = chr(Character::isDigit)
            .foldZeroOrMore(0, (sum, digit) -> sum + Character.digit(digit, 10))
            .parse("abc");

        assertTrue(empty.matches());
        assertEquals(0, empty.value());
        assertEquals(0, empty.input().position());
    }

    @Test
    void foldOneOrMoreRequiresAtLeastOneMatch() {
        Result<Integer> result = chr(Character::isDigit)
            .foldOneOrMore(0, (sum, digit) -> sum + Character.digit(digit, 10))
            .parse("abc");

        assertFalse(result.matches());
        assertEquals(0, result.input().position());
    }

    @Test
    void foldSupplierCreatesFreshAccumulatorPerParse() {
        Taker<StringBuilder> parser = chr(Character::isLetter)
            .foldZeroOrMoreFrom(StringBuilder::new, StringBuilder::append);

        Result<StringBuilder> first = parser.parse("ab");
        Result<StringBuilder> second = parser.parse("cd");

        assertTrue(first.matches());
        assertTrue(second.matches());
        assertEquals("ab", first.value().toString());
        assertEquals("cd", second.value().toString());
        assertNotSame(first.value(), second.value());
    }

    @Test
    void foldSeparatedByAccumulatesValuesAndCommitsTrailingSeparator() {
        Result<Integer> result = Numeric.integer
            .foldSeparatedBy(chr(','), 0, Integer::sum)
            .parse("1,2,3");

        assertTrue(result.matches());
        assertEquals(6, result.value());
        assertEquals(5, result.input().position());

        Result<Integer> trailing = Numeric.integer
            .foldSeparatedBy(chr(','), 0, Integer::sum)
            .parse("1,");

        assertFalse(trailing.matches());
        assertEquals(ResultType.PARTIAL, trailing.type());
    }

    @Test
    void foldZeroOrMoreSeparatedByAllowsEmptyInput() {
        Result<Integer> result = Numeric.integer
            .foldZeroOrMoreSeparatedBy(chr(','), 0, Integer::sum)
            .parse("abc");

        assertTrue(result.matches());
        assertEquals(0, result.value());
        assertEquals(0, result.input().position());
    }

    @Test
    void skipZeroOrMoreConsumesAndDiscardsValues() {
        Result<Void> result = chr('a').skipZeroOrMore().parse("aaab");

        assertTrue(result.matches());
        assertNull(result.value());
        assertEquals(3, result.input().position());
    }

    @Test
    void collectStringConcatenatesOneOrMoreValues() {
        Result<String> result = chr(Character::isLetter).collectString().parse("abc123");

        assertTrue(result.matches());
        assertEquals("abc", result.value());
        assertEquals(3, result.input().position());

        assertFalse(chr(Character::isLetter).collectString().parse("123").matches());
    }

    @Test
    void collectCharsScansOneOrMoreCharactersDirectly() {
        Result<String> result = collectChars(CharPredicate.asciiLetter).parse("abc123");

        assertTrue(result.matches());
        assertEquals("abc", result.value());
        assertEquals(3, result.input().position());

        assertFalse(collectChars(CharPredicate.asciiLetter).parse("123").matches());
    }

    @Test
    void skipWhileConsumesZeroOrMoreCharactersWithoutMaterializingText() {
        Result<Void> result = skipWhile(CharPredicate.asciiLetter).parse("abc123");

        assertTrue(result.matches());
        assertNull(result.value());
        assertEquals(3, result.input().position());

        Result<Void> empty = skipWhile(CharPredicate.asciiLetter).parse("123");
        assertTrue(empty.matches());
        assertEquals(0, empty.input().position());
    }

    @Test
    void countWhileConsumesAndCountsZeroOrMoreCharacters() {
        Result<Integer> result = countWhile(CharPredicate.asciiDigit).parse("123abc");

        assertTrue(result.matches());
        assertEquals(3, result.value());
        assertEquals(3, result.input().position());

        Result<Integer> empty = countWhile(CharPredicate.asciiDigit).parse("abc");
        assertTrue(empty.matches());
        assertEquals(0, empty.value());
        assertEquals(0, empty.input().position());
    }

    @Test
    void repeatUntilPropagatesCommittedTerminatorFailure() {
        var end = commit(string("!!"));
        var result = chr(c -> true).zeroOrMoreUntil(end).parseAll("!x!!");
        assertEquals(ResultType.PARTIAL, result.type());
        assertEquals(1, result.input().position());
    }

    @Test
    void repeatUntilConsumesTerminatorWhenFound() {
        Result<List<Character>> result = chr('a').zeroOrMoreUntil(chr(';')).parse("aa;z");

        assertTrue(result.matches());
        assertEquals(List.of('a', 'a'), result.value());
        assertEquals(3, result.input().position());
    }

    @Test
    void separatedByRequiresElementAfterConsumedSeparator() {
        Result<List<Character>> result = chr('a').oneOrMoreSeparatedBy(chr(',')).parse("a,");

        assertFalse(result.matches());
        assertEquals(ResultType.PARTIAL, result.type());
    }

    @Test
    void peekRequiresLookaheadWithoutConsumingIt() {
        Result<Character> result = chr('a').peek(chr('b')).parse("ab");

        assertTrue(result.matches());
        assertEquals('a', result.value());
        assertEquals(1, result.input().position());
    }

    @Test
    void onlyIfUsesValidationAsLookaheadFromOriginalPosition() {
        Result<Character> result = chr('a').onlyIf(chr('a')).parse("ab");

        assertTrue(result.matches());
        assertEquals('a', result.value());
        assertEquals(1, result.input().position());
    }

    @Test
    void recoverRunsRecoveryAtOriginalInputPosition() {
        Result<Character> result = string("ab").recover(chr('a')).parse("ax");

        assertTrue(result.matches());
        assertEquals('a', result.value());
        assertEquals(1, result.input().position());
    }

    @Test
    void recoverWithReceivesFailureAndCanReturnReplacementResult() {
        Result<String> result = chr('a').recoverWith(failure ->
            new Taker<>(in -> pure("fallback").apply(in)).apply(failure.input())
        ).parse("b");

        assertTrue(result.matches());
        assertEquals("fallback", result.value());
        assertEquals(0, result.input().position());
    }

    @Test
    void recoverWithReceivesCommittedFailure() {
        Result<String> result = commit(string("ab")).recoverWith(failure -> {
            assertEquals(ResultType.PARTIAL, failure.type());
            return pure("recovered").apply(failure.input());
        }).parse("ax");

        assertTrue(result.matches());
        assertEquals("recovered", result.value());
        assertEquals(1, result.input().position());
    }

    @Test
    void expectingRelabelsFailureAndPreservesCause() {
        Result<Character> result = chr('a').expecting("letter a").parse("b");

        assertFalse(result.matches());
        Failure<?> failure = (Failure<?>) result;
        assertEquals("letter a", failure.expected());
        assertNotNull(failure.cause());
    }

    @Test
    void labelAddsGrammarContextAndPreservesCause() {
        Result<Character> result = chr('a').label("letter").parse("b");

        assertFalse(result.matches());
        Failure<?> failure = (Failure<?>) result;
        assertEquals("letter", failure.expected());
        assertTrue(failure.context());
        assertNotNull(failure.cause());
        assertEquals("'a'", failure.cause().expected());
    }

    @Test
    void takeWhileRequiresAtLeastOneCharacter() {
        Result<String> result = takeWhile(CharPredicate.digit).parse("abc");

        assertFalse(result.matches());
        assertEquals(0, result.input().position());
    }

    @Test
    void takeUntilSucceedsToEofWhenTerminatorIsMissing() {
        Result<String> result = takeUntil(CharPredicate.is(';')).parse("abc");

        assertTrue(result.matches());
        assertEquals("abc", result.value());
        assertTrue(result.input().isEof());
    }

    @Test
    void iterateParseSkipsFailuresAndYieldsMatchesInOrder() {
        var iterator = Lexical.regex("\\d+").iterateParse(Input.of("a12b3"));

        assertTrue(iterator.hasNext());
        assertEquals("12", iterator.next());
        assertTrue(iterator.hasNext());
        assertEquals("3", iterator.next());
        assertFalse(iterator.hasNext());
        assertThrows(NoSuchElementException.class, iterator::next);
    }

    @Test
    void associativeChainsRejectZeroWidthIterations() {
        BinaryOperator<Integer> add = Integer::sum;
        Taker<Integer> element = pure(1);
        Taker<BinaryOperator<Integer>> operator = pure(add);
        List<Taker<Integer>> chains = List.of(
            element.chainLeftZeroOrMore(operator, 0),
            element.chainLeftOneOrMore(operator),
            element.chainRightZeroOrMore(operator, 0),
            element.chainRightOneOrMore(operator)
        );

        for (Taker<Integer> chain : chains) {
            Result<Integer> result = chain.parse("abc");

            assertFalse(result.matches());
            assertEquals(ResultType.NO_MATCH, result.type());
            assertEquals(0, result.input().position());
        }
    }

    @Test
    void refCanBeInitializedExactlyOnce() {
        Taker<Character> ref = Taker.ref();
        ref.set(chr('a'));

        assertEquals('a', ref.parse("a").value());
        assertThrows(IllegalStateException.class, () -> ref.set(chr('b')));
    }

    @Test
    void uninitializedRefThrowsWhenApplied() {
        Taker<Character> ref = Taker.ref();

        assertThrows(IllegalStateException.class, () -> ref.parse("a"));
    }

    @Test
    void directRecursiveRefFailsInsteadOfRecursingForever() {
        Taker<String> ref = Taker.ref();
        ref.set(pure("").skipThen(ref));

        Result<String> result = ref.parse("a");

        assertFalse(result.matches());
        assertEquals(ResultType.NO_MATCH, result.type());
    }

    @Test
    void emptyChoiceIsRejectedAtConstructionTime() {
        assertThrows(IllegalArgumentException.class, () -> Combinators.oneOf(List.<Taker<Character>>of()));
    }

    @Test
    void invalidFactoryArgumentsAreRejectedAtConstructionTime() {
        assertThrows(NullPointerException.class, () -> Combinators.not(null));
        assertThrows(NullPointerException.class, () -> Combinators.oneOf((List<Taker<Character>>) null));
        assertThrows(IllegalArgumentException.class, () -> Combinators.oneOf(new char[0]));
        assertThrows(NullPointerException.class, () -> Lexical.string(null));
        assertThrows(IllegalArgumentException.class, () -> Chars.oneOf(""));
        assertThrows(NullPointerException.class, () -> chr('a').peek(null));
    }

    private static String join(List<?> values) {
        StringBuilder builder = new StringBuilder();
        for (Object value : values) {
            builder.append(value);
        }
        return builder.toString();
    }
}
