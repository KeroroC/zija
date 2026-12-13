package com.zija.ledger.internal;

import com.zija.ledger.internal.persistence.LedgerMapper;
import com.zija.ledger.internal.persistence.LedgerRevision;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Predicate;

import static java.math.BigDecimal.ZERO;

@Service
class LedgerReports {
    record Totals(BigDecimal income, BigDecimal expense) {
        Totals include(LedgerRevision row) {
            return switch (row.type()) {
                case "INCOME" -> new Totals(income.add(row.amount()), expense);
                case "REFUND" -> new Totals(income, expense.subtract(row.amount()));
                default -> new Totals(income, expense.add(row.amount()));
            };
        }
    }

    record Stats(BigDecimal income, BigDecimal expense, BigDecimal balance, long count,
                 BigDecimal previousExpense, BigDecimal yearAgoExpense, Map<String, BigDecimal> byCategory,
                 Map<String, BigDecimal> byMember, Map<String, Totals> trend) {}

    record Period(LocalDate from, LocalDate to) {
        Period {
            if (from == null || to == null || from.isAfter(to) || from.getYear() < 1900 || to.getYear() > 2200
                    || to.isAfter(from.plusYears(10))) {
                throw new IllegalArgumentException("请选择有效日期范围，最长十年");
            }
        }

        Period previous() {
            if (from.getDayOfYear() == 1 && from.plusYears(1).minusDays(1).equals(to)) {
                return yearAgo();
            }
            if (from.getDayOfMonth() == 1 && YearMonth.from(from).equals(YearMonth.from(to))) {
                var last = YearMonth.from(from).minusMonths(1);
                return new Period(last.atDay(1), to.equals(YearMonth.from(to).atEndOfMonth())
                        ? last.atEndOfMonth() : to.minusMonths(1));
            }
            return new Period(from.minusDays(ChronoUnit.DAYS.between(from, to) + 1), from.minusDays(1));
        }

        Period yearAgo() {
            return new Period(from.minusYears(1), to.minusYears(1));
        }
    }

    private final LedgerMapper mapper;

    LedgerReports(LedgerMapper mapper) {
        this.mapper = mapper;
    }

    Stats summarize(LedgerScope scope, String book, Period time, List<LedgerRevision> entries,
                    Map<UUID, String> names, Predicate<LedgerRevision> filter) {
        var categories = new TreeMap<String, BigDecimal>();
        var members = new TreeMap<String, BigDecimal>();
        var trend = new TreeMap<String, Totals>();
        boolean monthly = ChronoUnit.DAYS.between(time.from(), time.to()) > 62;
        var total = new Totals(ZERO, ZERO);
        long count = 0;
        for (var row : entries) {
            if (row.deleted() || !filter.test(row)) continue;
            count++;
            total = total.include(row);
            String key = monthly ? YearMonth.from(row.date()).toString() : row.date().toString();
            trend.put(key, trend.getOrDefault(key, new Totals(ZERO, ZERO)).include(row));
            if (!row.type().equals("INCOME")) {
                var amount = row.type().equals("REFUND") ? row.amount().negate() : row.amount();
                categories.merge(row.category().split("/", 2)[0], amount, BigDecimal::add);
                if (book.equals("SHARED")) {
                    members.merge(names.getOrDefault(row.accountId(), "已退出成员"), amount, BigDecimal::add);
                }
            }
        }
        return new Stats(total.income(), total.expense(), total.income().subtract(total.expense()), count,
                expense(scope, book, time.previous(), filter), expense(scope, book, time.yearAgo(), filter),
                categories, members, trend);
    }

    private BigDecimal expense(LedgerScope scope, String book, Period time, Predicate<LedgerRevision> filter) {
        var total = new Totals(ZERO, ZERO);
        for (var row : mapper.range(scope, book, time.from(), time.to())) {
            if (!row.deleted() && filter.test(row)) total = total.include(row);
        }
        return total.expense();
    }
}
