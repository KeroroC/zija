package com.zija.ledger.internal;

import com.zija.ai.AiApi;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class LedgerInterpreterTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 13);
    private static final List<String> CATEGORIES = List.of("饮食", "饮食/咖啡", "交通");
    private final AiApi ai = mock(AiApi.class);
    private final LedgerInterpreter interpreter = new LedgerInterpreter(ai, JsonMapper.builder().build(),
            "ledger:7b", "http://localhost:11434");

    @Test
    void matchesAmountsOnceAndAppliesMemberCorrectionsWithoutSendingRules() {
        respond("""
                {"book":"SHARED","items":[
                  {"type":"EXPENSE","description":"瑞幸咖啡","amount":21.5,"category":"饮食","merchant":"无关商家"},
                  {"type":"EXPENSE","description":"打车","amount":38,"category":"交通"}
                ]}
                """);
        var result = parse("瑞幸咖啡 21.5 元，打车三十八块");
        assertThat(result.book()).isEqualTo("PERSONAL");
        assertThat(result.question()).isNull();
        assertThat(result.items()).extracting(LedgerDraft::category).containsExactly("饮食/咖啡", "交通");
        assertThat(result.items().getFirst().merchant()).isNull();
        assertThat(result.items().getFirst().amount().toPlainString()).isEqualTo("21.50");
        verify(ai).complete(argThat(request -> request.localJsonModel().equals("ledger:7b")
                && !request.prompt().contains("从未提及的商家")));
    }

    @Test
    void explicitBookSuffixWinsAndConflictingSelectionsNeverAutoSave() {
        assertThat(LedgerInterpreter.requestedBook("午饭25，记到个人账本", "SHARED")).isEqualTo("PERSONAL");
        assertThat(LedgerInterpreter.requestedBook("午饭25，记入家庭账本", "PERSONAL")).isEqualTo("SHARED");
        assertThatThrownBy(() -> parse("个人账本午饭25，家庭账本买菜60"))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(ai);
    }

    @Test
    void swappedAmountsRequireReview() {
        respond("""
                {"items":[{"description":"早饭","amount":25,"category":"饮食","type":"EXPENSE"},
                          {"description":"午饭","amount":8,"category":"饮食","type":"EXPENSE"}]}
                """);
        assertThat(parse("早饭8，午饭25").question()).isNotBlank();
    }

    @Test
    void explicitBookAndDayAreTakenFromUserText() {
        respond("""
                {"items":[{"description":"买菜","amount":60,"category":"饮食","type":"EXPENSE","date":"2026-12-04"}]}
                """);
        var result = parse("家庭买菜，上周五花了60");
        assertThat(result.book()).isEqualTo("SHARED");
        assertThat(result.question()).isNull();
        assertThat(result.items().getFirst().date()).isEqualTo(TODAY.minusDays(9));
        assertThat(parse("昨天买菜花了60").question()).isNotBlank();
        assertThat(parse("买菜花了60").question()).isNotBlank();
    }

    @Test
    void quantitiesApproximateAndMissingAmountsRequireClarification() {
        respond("""
                {"items":[{"description":"牛奶","amount":2,"category":"饮食","type":"EXPENSE"}]}
                """);
        for (String text : List.of("牛奶 2 箱", "牛奶12", "牛奶2.123", "牛奶", "牛奶大约2元", "牛奶2美元",
                "牛奶2元，打车38", "牛奶2月3号")) {
            assertThat(parse(text).question()).as(text).isNotBlank();
        }
        respond("""
                {"items":[{"description":"牛奶","amount":2,"category":"饮食","type":"EXPENSE"},
                          {"description":"牛奶","amount":2,"category":"饮食","type":"EXPENSE"}]}
                """);
        var result = parse("牛奶2元");
        assertThat(result.question()).isNotBlank();
        assertThat(result.items()).hasSize(1);
    }

    @Test
    void queryIntentNeverReturnsDraftsEvenIfModelDisagrees() {
        respond("""
                {"items":[{"description":"打车","amount":20,"category":"交通","type":"EXPENSE"}]}
                """);
        assertThat(parse("打车20元？").items()).isEmpty();
        var answer = interpreter.interpret("打车20元", "PERSONAL", TODAY, CATEGORIES, Map.of(), true);
        assertThat(answer.items()).isEmpty();
        assertThat(answer.question()).isNotBlank();
    }

    @Test
    void mainRangeComesFromQuestionAndComparisonRemainsReadOnly() {
        respond("""
                {"query":{"category":"饮食","from":"2026-11-01","to":"2026-11-30"}}
                """);
        var answer = parse("这个月吃饭花了多少钱，和上个月比呢？");
        assertThat(answer.query()).isEqualTo(new LedgerInterpreter.Query(TODAY.withDayOfMonth(1), TODAY, "饮食", null));
        assertThat(parse("最近7天吃饭花了多少").query().from()).isEqualTo(TODAY.minusDays(6));
        assertThat(parse("上月吃饭花了多少").query().to()).isEqualTo(TODAY.withDayOfMonth(1).minusDays(1));
    }

    @Test
    void rejectsRemoteEndpointsAndDoesNotEchoProviderErrors() {
        var blocked = new LedgerInterpreter(ai, JsonMapper.builder().build(), "", "http://203.0.113.1");
        assertThatThrownBy(() -> blocked.interpret("午饭20", "PERSONAL", TODAY, CATEGORIES, Map.of(), false))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("本地 AI");
        verifyNoInteractions(ai);
        respond("午饭20 无效响应");
        assertThatThrownBy(() -> parse("午饭20")).isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining("午饭20").hasNoCause();
    }

    private void respond(String content) {
        when(ai.complete(any())).thenReturn(new AiApi.ChatReply(content));
    }

    private LedgerInterpreter.Interpretation parse(String text) {
        return interpreter.interpret(text, "PERSONAL", TODAY, CATEGORIES,
                Map.of("瑞幸", "饮食/咖啡", "从未提及的商家", "交通"), false);
    }
}
