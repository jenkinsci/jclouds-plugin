package jenkins.plugins.jclouds.internal;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;

import hudson.util.FormValidation;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class IdValidationTest {

    @Test
    void testExactIdIsValid() {
        final FormValidation v = validate("b", List.of("abc", "b", "bb"));
        assertThat(v.kind, equalTo(FormValidation.Kind.OK));
        assertThat(v.getMessage(), equalTo("Thing Id is valid."));
    }

    @Test
    void testExactIdWinsOverEarlierSimilarOnes() {
        assertThat(validate("1", List.of("14", "134", "1")).kind, equalTo(FormValidation.Kind.OK));
    }

    @Test
    void testAlphabeticallyFirstSimilarIdIsSuggested() {
        final FormValidation v = validate("1", List.of("31", "14", "21"));
        assertThat(v.kind, equalTo(FormValidation.Kind.WARNING));
        assertThat(v.getMessage(), equalTo("Sorry cannot find the thing id, Did you mean: 14?<br>14"));
    }

    @Test
    void testUnknownIdIsAnError() {
        final FormValidation v = validate("x", List.of("a", "b"));
        assertThat(v.kind, equalTo(FormValidation.Kind.ERROR));
        assertThat(v.getMessage(), equalTo("Invalid Thing Id, please check the value and try again."));
    }

    @Test
    void testMissingItemsAndIdsAreSkipped() {
        assertThat(validate("a", null).kind, equalTo(FormValidation.Kind.ERROR));
        assertThat(validate("a", Arrays.asList(null, "a")).kind, equalTo(FormValidation.Kind.OK));
    }

    private static FormValidation validate(String id, List<String> items) {
        return IdValidation.validate("Thing Id", id, items, Function.identity());
    }
}
