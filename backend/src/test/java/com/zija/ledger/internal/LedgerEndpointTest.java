package com.zija.ledger.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zija.AbstractMockMvcIntegrationTest;
import com.zija.TestDb;
import com.zija.ZijaPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.List;
import java.util.UUID;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@AutoConfigureMockMvc
class LedgerEndpointTest extends AbstractMockMvcIntegrationTest {
    static final String ROOT = "/api/v1/ledger";
    static final String MEAL = """
            {"type":"EXPENSE","amount":21.50,"category":"饮食","description":"黄焖鸡米饭","date":"2026-12-13"}
            """.trim();
    static final String RANGE = "?from=2026-12-01&to=2026-12-31&book=";
    final UUID family = UUID.randomUUID();
    final ZijaPrincipal alice = new ZijaPrincipal(UUID.randomUUID(), "alice", "Alice", "hash", true);
    final ZijaPrincipal owner = new ZijaPrincipal(UUID.randomUUID(), "owner", "Owner", "hash", true);
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean com.zija.ZijaSessionInvalidator sessions;

    @BeforeEach
    void setup() {
        TestDb.cleanAll(jdbc);
        jdbc.update("INSERT INTO household(id, name) VALUES (?, '家')", family);
        for (var person : List.of(alice, owner)) {
            jdbc.update("""
                    INSERT INTO account(id, username, username_normalized, password_hash, display_name)
                    VALUES (?, ?, ?, 'unused', ?)
                    """, person.getAccountId(), person.getUsername(), person.getUsername(), person.getDisplayName());
            jdbc.update("INSERT INTO member(id, household_id, account_id, role) VALUES (?, ?, ?, ?)",
                    UUID.randomUUID(), family, person.getAccountId(), person == alice ? "MEMBER" : "OWNER");
        }
    }

    ResultActions create(String book, String items, UUID key) throws Exception {
        return mvc.perform(post(ROOT + "/entries").with(user(alice)).with(csrf())
                .header("Idempotency-Key", key).contentType("application/json")
                .content("{\"book\":\"" + book + "\",\"items\":[" + items + "]}"));
    }

    String id(ResultActions result) throws Exception {
        return new ObjectMapper().readTree(result.andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsByteArray()).get(0).get("id").asText();
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "ledger.ollama", matches = "true")
    void localOllamaParsesMealThenFindsItInThePersonalBook() throws Exception {
        jdbc.update("INSERT INTO ai_provider_setting(singleton_key, enabled, provider_id) VALUES (1, true, 'ollama')");
        String result = mvc.perform(post(ROOT + "/parse").with(user(alice)).with(csrf())
                        .contentType("application/json").content("""
                                {"book":"PERSONAL","text":"黄焖鸡米饭，21.5"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.question").doesNotExist())
                .andExpect(jsonPath("$.items[0].description").value("黄焖鸡米饭"))
                .andExpect(jsonPath("$.items[0].category").value("饮食"))
                .andExpect(jsonPath("$.items[0].amount").value(21.5))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        String meal = new ObjectMapper().readTree(result).path("items").get(0).toString();
        create("PERSONAL", meal, UUID.randomUUID()).andExpect(status().isOk());
        mvc.perform(post(ROOT + "/ask").with(user(alice)).with(csrf())
                        .contentType("application/json").content("""
                                {"book":"PERSONAL","text":"这个月吃饭花了多少钱？"}
                                """))
                .andExpect(status().isOk()).andExpect(jsonPath("$.stats.expense").value(21.5));
    }

    @Test
    void duplicateAndInvalidGroupsLeaveNoPartialWrites() throws Exception {
        var key = UUID.randomUUID();
        id(create("PERSONAL", MEAL, key));
        var extra = MEAL.replace("21.50", "8.10");
        create("PERSONAL", extra, key).andExpect(status().isConflict());
        create("PERSONAL", extra + "," + MEAL, UUID.randomUUID()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("ledger_duplicate"));
        create("PERSONAL", extra + "," + MEAL.replace("21.50", "0.011"), UUID.randomUUID())
                .andExpect(status().isBadRequest());
        mvc.perform(get(ROOT + "/state" + RANGE + "PERSONAL").with(user(alice)))
                .andExpect(jsonPath("$.stats.count").value(1));
    }

    @Test
    void sharedRefundReducesExpenseOnTheRefundDateAndCannotExceedOriginal() throws Exception {
        var entry = id(create("SHARED", MEAL.replace("12-13", "11-13"), UUID.randomUUID()));
        String refund = MEAL.replace("EXPENSE", "REFUND").replace("21.50", "12.00")
                .replace("{", "{\"refundOf\":\"" + entry + "\",");
        create("SHARED", refund, UUID.randomUUID()).andExpect(status().isOk());
        create("SHARED", refund.replace("12.00", "10.00"), UUID.randomUUID()).andExpect(status().isBadRequest());
        mvc.perform(get(ROOT + "/state" + RANGE + "SHARED").with(user(owner)))
                .andExpect(jsonPath("$.stats.expense").value(-12))
                .andExpect(jsonPath("$.stats.previousExpense").value(21.5))
                .andExpect(jsonPath("$.stats.income").value(0));
    }

    @Test
    void categoryCorrectionAndReceiptHistoryStayPrivateAndStaleChangesFail() throws Exception {
        String receipt = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jRZkAAAAASUVORK5CYII=";
        String original = MEAL.replace("{", "{\"receipt\":\"" + receipt + "\",");
        String path = ROOT + "/entries/" + id(create("PERSONAL", original, UUID.randomUUID()));
        mvc.perform(get(path).with(user(alice))).andExpect(jsonPath("$.receipt").value(receipt));
        String change = MEAL.replace("{", "{\"version\":1,").replace("饮食", "饮食/午餐");
        mvc.perform(put(path).with(user(alice)).with(csrf()).contentType("application/json").content(change))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(2));
        mvc.perform(put(path).with(user(alice)).with(csrf()).contentType("application/json").content(change))
                .andExpect(status().isConflict());
        mvc.perform(get(path + "/history").with(user(alice)))
                .andExpect(jsonPath("$[0].action").value("UPDATE"))
                .andExpect(jsonPath("$[1].snapshot.receipt").value(receipt));
        mvc.perform(get(ROOT + "/state" + RANGE + "PERSONAL").with(user(alice)))
                .andExpect(jsonPath("$.rules['黄焖鸡米饭']").value("饮食/午餐"));
        mvc.perform(get(ROOT + "/state" + RANGE + "SHARED").with(user(alice)))
                .andExpect(jsonPath("$.rules").isEmpty());
        mvc.perform(get(ROOT + "/state" + RANGE + "PERSONAL").with(user(owner)))
                .andExpect(jsonPath("$.rules").isEmpty());
    }

    @Test
    void undoWholeGroupPreservesVersionsAndAllowsRestore() throws Exception {
        UUID batch = UUID.randomUUID();
        String entry = id(create("SHARED", MEAL + "," + MEAL.replace("21.50", "8.00"), batch));
        mvc.perform(post(ROOT + "/batches/" + batch + "/undo").with(user(alice)).with(csrf()))
                .andExpect(status().isNoContent());
        mvc.perform(get(ROOT + "/state" + RANGE + "SHARED").with(user(owner)))
                .andExpect(jsonPath("$.stats.count").value(0));
        mvc.perform(post(ROOT + "/entries/" + entry + "/restore").with(user(owner)).with(csrf())
                        .contentType("application/json").content("{\"version\":2}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(3));
        mvc.perform(get(ROOT + "/state" + RANGE + "SHARED").with(user(alice)))
                .andExpect(jsonPath("$.stats.expense").value(21.5));
    }

    @Test
    void defaultBookAndCustomCategoriesFollowTheirOwnVisibility() throws Exception {
        mvc.perform(post(ROOT + "/settings").with(user(alice)).with(csrf()).contentType("application/json")
                        .content("""
                                {"book":"SHARED","defaultBook":"SHARED","category":"运动/游泳"}
                                """))
                .andExpect(status().isNoContent());
        mvc.perform(get(ROOT + "/state").with(user(alice)))
                .andExpect(jsonPath("$.book").value("SHARED"));
        mvc.perform(get(ROOT + "/state?book=SHARED").with(user(owner)))
                .andExpect(jsonPath("$.defaultBook").value("PERSONAL"))
                .andExpect(jsonPath("$.categories", org.hamcrest.Matchers.hasItem("运动/游泳")));
    }

    @Test
    void ownerCannotReadPersonalEntriesOrHistory() throws Exception {
        var key = UUID.randomUUID();
        var entry = id(create("PERSONAL", MEAL, key));
        create("PERSONAL", MEAL, key).andExpect(jsonPath("$[0].id").value(entry));
        mvc.perform(get(ROOT + "/state" + RANGE + "PERSONAL").with(user(alice)))
                .andExpect(jsonPath("$.stats.expense").value(21.5));
        mvc.perform(get(ROOT + "/state" + RANGE + "PERSONAL").with(user(owner)))
                .andExpect(jsonPath("$.entries").isEmpty());
        for (String suffix : List.of("", "/history")) {
            mvc.perform(get(ROOT + "/entries/" + entry + suffix).with(user(owner)))
                    .andExpect(status().isNotFound());
        }
    }
}
