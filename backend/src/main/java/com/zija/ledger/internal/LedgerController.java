package com.zija.ledger.internal;

import com.zija.ZijaPrincipal;
import com.zija.household.HouseholdApi;
import com.zija.household.RequireMember;
import com.zija.ledger.internal.persistence.LedgerMapper;
import com.zija.ledger.internal.persistence.LedgerRevision;
import com.zija.shared.ZijaProblems;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

@RestController
@RequireMember
@RequestMapping("/api/v1/ledger")
class LedgerController {
    private final HouseholdApi households;
    private final LedgerCommands commands;
    private final LedgerMapper mapper;
    private final LedgerSettings settings;
    private final LedgerReports reports;
    private final Clock clock;
    private final LedgerInterpreter interpreter;

    LedgerController(HouseholdApi households, LedgerCommands commands, LedgerMapper mapper,
                     LedgerSettings settings, LedgerReports reports, Clock clock, LedgerInterpreter interpreter) {
        this.households = households;
        this.commands = commands;
        this.mapper = mapper;
        this.settings = settings;
        this.reports = reports;
        this.clock = clock;
        this.interpreter = interpreter;
    }

    private LedgerScope scope(ZijaPrincipal principal) {
        return LedgerScope.of(households.requireActiveMember(principal.getAccountId()));
    }

    private Map<UUID, String> names(LedgerScope scope) {
        var result = new HashMap<UUID, String>();
        var members = households.findMembers(scope.householdId());
        for (var member : members) {
            String name = member.displayName();
            if (members.stream().filter(m -> Objects.equals(m.displayName(), member.displayName())).count() > 1) {
                name += " (" + member.username() + ")";
            }
            result.put(member.accountId(), name);
        }
        return result;
    }

    record Entry(UUID id, int version, UUID batchId, UUID accountId, String displayName,
                 boolean deleted, boolean editable, String type, BigDecimal amount, String description,
                 String category, LocalDate date, String merchant, String payment, String note, String tags,
                 String receipt, UUID refundOf, boolean hasReceipt) {
        static Entry of(LedgerRevision r, LedgerScope scope, Map<UUID, String> names) {
            return new Entry(r.id(), r.version(), r.batchId(), r.accountId(),
                    names.getOrDefault(r.accountId(), "已退出成员"), r.deleted(), scope.canEdit(r.accountId()),
                    r.type(), r.amount(), r.description(), r.category(), r.date(), r.merchant(), r.payment(),
                    r.note(), r.tags(), r.receipt(), r.refundOf(), r.hasReceipt());
        }
    }

    record State(String book, String defaultBook, LocalDate today, UUID accountId, boolean owner,
                 List<String> categories, Map<String, String> rules, List<Entry> entries, LedgerReports.Stats stats) {}

    @GetMapping("/state")
    State state(@AuthenticationPrincipal ZijaPrincipal principal, @RequestParam(required = false) String book,
                @RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to) {
        var scope = scope(principal);
        var today = LocalDate.now(clock);
        var time = new LedgerReports.Period(from == null ? today.withDayOfMonth(1) : from,
                to == null ? YearMonth.from(today).atEndOfMonth() : to);
        if (book == null) book = settings.load(scope, "PERSONAL").defaultBook();
        var prefs = settings.load(scope, book);
        var names = names(scope);
        var entries = mapper.range(scope, book, time.from(), time.to());
        return new State(book, prefs.defaultBook(), today, scope.accountId(), scope.owner(), prefs.categories(),
                prefs.rules(), entries.stream().map(r -> Entry.of(r, scope, names)).toList(),
                reports.summarize(scope, book, time, entries, names, r -> true));
    }

    @PostMapping("/settings")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void configure(@AuthenticationPrincipal ZijaPrincipal principal, @RequestBody LedgerSettings.Change change) {
        settings.change(scope(principal), change);
    }

    @PostMapping("/entries")
    List<Entry> create(@AuthenticationPrincipal ZijaPrincipal principal, @RequestHeader("Idempotency-Key") UUID key,
                       @RequestBody LedgerCommands.Batch batch) {
        var scope = scope(principal);
        var names = names(scope);
        return commands.create(scope, key, batch).stream().map(r -> Entry.of(r, scope, names)).toList();
    }

    private List<LedgerRevision> history(LedgerScope scope, UUID id) {
        var rows = mapper.history(scope, id);
        if (rows.isEmpty()) throw LedgerFailure.missing();
        return rows;
    }

    @GetMapping("/entries/{id}")
    Entry detail(@AuthenticationPrincipal ZijaPrincipal principal, @PathVariable UUID id) {
        var scope = scope(principal);
        return Entry.of(history(scope, id).getFirst(), scope, names(scope));
    }

    @GetMapping("/entries/{id}/history")
    List<Map<String, Object>> revisions(@AuthenticationPrincipal ZijaPrincipal principal, @PathVariable UUID id) {
        var scope = scope(principal);
        var names = names(scope);
        return history(scope, id).stream().map(r -> Map.<String, Object>of(
                "action", r.action(), "at", r.at(), "actor", names.getOrDefault(r.actorId(), "已退出成员"),
                "snapshot", Entry.of(r, scope, names))).toList();
    }

    record Edit(int version, String type, BigDecimal amount, String description, String category, LocalDate date,
                String merchant, String payment, String note, String tags, String receipt, UUID refundOf) {}

    @PutMapping("/entries/{id}")
    Entry update(@AuthenticationPrincipal ZijaPrincipal principal, @PathVariable UUID id, @RequestBody Edit edit) {
        var scope = scope(principal);
        var draft = new LedgerDraft(edit.type(), edit.amount(), edit.description(), edit.category(), edit.date(),
                edit.merchant(), edit.payment(), edit.note(), edit.tags(), edit.receipt(), edit.refundOf());
        return Entry.of(commands.change(scope, id, edit.version(), "UPDATE", draft), scope, names(scope));
    }

    record Version(int version) {}

    @PostMapping("/entries/{id}/{action:delete|restore}")
    Entry change(@AuthenticationPrincipal ZijaPrincipal principal, @PathVariable UUID id,
                 @PathVariable String action, @RequestBody Version version) {
        var scope = scope(principal);
        return Entry.of(commands.change(scope, id, version.version(), action.toUpperCase(Locale.ROOT), null),
                scope, names(scope));
    }

    @PostMapping("/batches/{batchId}/undo")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void undo(@AuthenticationPrincipal ZijaPrincipal principal, @PathVariable UUID batchId) {
        commands.undo(scope(principal), batchId);
    }

    record Prompt(String book, String text) {}
    record Parsed(String book, List<LedgerDraft> items, String question, Answer query) {}
    record Answer(String answer, String book, LocalDate from, LocalDate to, String category, String keyword,
                  LedgerReports.Stats stats, java.time.Instant queriedAt) {}

    @PostMapping("/parse")
    Parsed parse(@AuthenticationPrincipal ZijaPrincipal principal, @RequestBody Prompt input) {
        var scope = scope(principal);
        var result = interpret(scope, input, false);
        return new Parsed(result.book(), result.items(), result.question(),
                result.query() == null ? null : answer(scope, result));
    }

    @PostMapping("/ask")
    Answer ask(@AuthenticationPrincipal ZijaPrincipal principal, @RequestBody Prompt input) {
        var scope = scope(principal);
        var result = interpret(scope, input, true);
        if (result.query() == null) throw new IllegalArgumentException("请说明查账时间和范围");
        return answer(scope, result);
    }

    private LedgerInterpreter.Interpretation interpret(LedgerScope scope, Prompt input, boolean queryOnly) {
        if (input.text() == null || input.text().length() > 2000) throw new IllegalArgumentException("请检查输入长度");
        String book = LedgerInterpreter.requestedBook(input.text(), LedgerSettings.checkBook(input.book()));
        var prefs = settings.load(scope, book);
        return interpreter.interpret(input.text(), book, LocalDate.now(clock), prefs.categories(),
                prefs.rules(), queryOnly);
    }

    private Answer answer(LedgerScope scope, LedgerInterpreter.Interpretation result) {
        var q = result.query();
        var time = new LedgerReports.Period(q.from(), q.to());
        var rows = mapper.range(scope, result.book(), time.from(), time.to());
        var stats = reports.summarize(scope, result.book(), time, rows, names(scope), r ->
                (q.category() == null || r.category().equals(q.category()) || r.category().startsWith(q.category() + "/"))
                && (q.keyword() == null || r.description().contains(q.keyword())
                    || Objects.toString(r.merchant(), "").contains(q.keyword())
                    || Objects.toString(r.tags(), "").contains(q.keyword())
                    || Objects.toString(r.note(), "").contains(q.keyword())));
        String label = result.book().equals("SHARED") ? "家庭共享账本" : "个人账本";
        var delta = stats.expense().subtract(stats.previousExpense());
        String comparison = delta.signum() == 0 ? "持平" : (delta.signum() > 0 ? "增加" : "减少")
                + delta.abs().toPlainString() + " 元";
        if (stats.previousExpense().signum() > 0 && delta.signum() != 0) {
            comparison += "（" + delta.abs().movePointRight(2)
                    .divide(stats.previousExpense(), 1, java.math.RoundingMode.HALF_UP) + "%）";
        }
        String answer = "%s，%s 至 %s，%s%s共 %d 笔。支出 %s 元，收入 %s 元，结余 %s 元。上期支出 %s 元，本期%s。"
                .formatted(label, q.from(), q.to(), Objects.toString(q.category(), ""),
                        Objects.toString(q.keyword(), ""), stats.count(), stats.expense(), stats.income(),
                        stats.balance(), stats.previousExpense(), comparison);
        return new Answer(answer, result.book(), q.from(), q.to(), q.category(), q.keyword(), stats, clock.instant());
    }

    @ExceptionHandler(LedgerFailure.class)
    ProblemDetail failure(LedgerFailure ex, HttpServletRequest request) {
        return ZijaProblems.of(request, ex.status, ex.getMessage(), ex.code);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail invalid(IllegalArgumentException ex, HttpServletRequest request) {
        return ZijaProblems.of(request, HttpStatus.BAD_REQUEST, ex.getMessage(), "ledger_invalid");
    }
}
