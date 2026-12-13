package com.zija.ledger.internal;

import com.zija.ledger.internal.persistence.LedgerMapper;
import com.zija.ledger.internal.persistence.LedgerRevision;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.RoundingMode;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

@Service
class LedgerCommands {
    private final LedgerMapper mapper;
    private final LedgerSettings settings;
    private final tools.jackson.databind.ObjectMapper json;

    LedgerCommands(LedgerMapper mapper, LedgerSettings settings, tools.jackson.databind.ObjectMapper json) {
        this.mapper = mapper;
        this.settings = settings;
        this.json = json;
    }

    record Batch(String book, List<LedgerDraft> items, Boolean confirmDuplicate) {}

    @Transactional
    public List<LedgerRevision> create(LedgerScope scope, UUID key, Batch batch) {
        String book = LedgerSettings.checkBook(batch.book());
        if (batch.items() == null || batch.items().isEmpty() || batch.items().size() > 30) {
            throw new IllegalArgumentException("每次请提交 1 至 30 笔账目");
        }
        mapper.lock(scope.householdId());
        String hash = fingerprint(batch);
        var previous = mapper.batch(scope, key, true);
        if (!previous.isEmpty()) {
            if (!previous.getFirst().requestHash().equals(hash)) throw LedgerFailure.conflict();
            return previous;
        }
        var rows = new ArrayList<LedgerRevision>();
        var categories = settings.load(scope, book).categories();
        for (var draft : batch.items()) {
            var row = revision(scope, UUID.randomUUID(), 1, book, scope.accountId(), key, hash,
                    rows.size(), "CREATE", draft, categories);
            if (!Boolean.TRUE.equals(batch.confirmDuplicate()) && mapper.duplicate(scope, row)) {
                throw new LedgerFailure(HttpStatus.CONFLICT, "ledger_duplicate", "五分钟内已有相似账目，仍要记账吗？");
            }
            mapper.append(row);
            rows.add(row);
        }
        return rows;
    }

    private String fingerprint(Batch batch) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(json.writeValueAsBytes(List.of(batch.book(), batch.items()))));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Transactional
    public LedgerRevision change(LedgerScope scope, UUID id, int version, String action, LedgerDraft replacement) {
        mapper.lock(scope.householdId());
        var current = current(scope, id);
        if (!scope.canEdit(current.accountId())) {
            throw new LedgerFailure(HttpStatus.FORBIDDEN, "ledger_forbidden", "无权修改这笔账目");
        }
        if (version != current.version() || current.deleted() != action.equals("RESTORE")) {
            throw LedgerFailure.conflict();
        }
        var draft = replacement == null ? current.draft() : replacement;
        var next = appendChange(scope, current, action, draft);
        if (replacement != null && !next.category().equals(current.category())
                && current.description().equals(next.description()) && current.accountId().equals(scope.accountId())) {
            settings.correct(scope, current.book(), next.description(), next.category());
        }
        return next;
    }

    @Transactional
    public void undo(LedgerScope scope, UUID batchId) {
        mapper.lock(scope.householdId());
        var rows = mapper.batch(scope, batchId, false);
        if (rows.isEmpty()) throw LedgerFailure.missing();
        for (var row : rows) {
            if (row.version() != 1) throw LedgerFailure.conflict();
            appendChange(scope, row, "UNDO", row.draft());
        }
    }

    private LedgerRevision appendChange(LedgerScope scope, LedgerRevision old, String action, LedgerDraft draft) {
        var next = revision(scope, old.id(), old.version() + 1, old.book(), old.accountId(),
                old.batchId(), old.requestHash(), old.batchIndex(), action, draft,
                settings.load(scope, old.book()).categories());
        if (old.type().equals("EXPENSE")) {
            var refunded = mapper.refunded(scope, old.id(), old.id());
            if (refunded.signum() > 0 && (next.deleted() || !next.type().equals("EXPENSE")
                    || !next.category().equals(old.category()) || next.amount().compareTo(refunded) < 0
                    || !next.date().equals(old.date()))) {
                throw new IllegalArgumentException("请先处理已关联的退款");
            }
        }
        mapper.append(next);
        return next;
    }

    private LedgerRevision current(LedgerScope scope, UUID id) {
        var history = mapper.history(scope, id);
        if (history.isEmpty()) throw LedgerFailure.missing();
        return history.getFirst();
    }

    private LedgerRevision revision(LedgerScope scope, UUID id, int version, String book, UUID author,
                                    UUID batchId, String hash, int index, String action, LedgerDraft d,
                                    List<String> categories) {
        if (d == null || d.type() == null || !Set.of("EXPENSE", "INCOME", "REFUND").contains(d.type())
                || d.date() == null || d.date().getYear() < 1900 || d.date().getYear() > 2200
                || d.description() == null || d.description().isBlank()) {
            throw new IllegalArgumentException("请填写有效的日期、类型和摘要");
        }
        if (d.amount() == null || d.amount().signum() <= 0 || d.amount().scale() > 2
                || d.amount().precision() - d.amount().scale() > 12) {
            throw new IllegalArgumentException("金额须大于零，最多两位小数");
        }
        if (d.category() == null || !categories.contains(d.category())) {
            throw new IllegalArgumentException("请选择已有的收支分类");
        }
        if (d.refundOf() != null && !action.equals("DELETE") && !action.equals("UNDO")) {
            var original = current(scope, d.refundOf());
            if (!d.type().equals("REFUND") || id.equals(original.id()) || original.deleted()
                    || !original.book().equals(book) || !original.type().equals("EXPENSE")
                    || !original.category().equals(d.category()) || original.date().isAfter(d.date())
                    || mapper.refunded(scope, original.id(), id).add(d.amount()).compareTo(original.amount()) > 0) {
                throw new IllegalArgumentException("请检查退款关联的支出、分类、日期和可退金额");
            }
        }
        var image = validateReceipt(d.receipt());
        return new LedgerRevision(id, version, scope.householdId(), book, author, batchId, hash, index,
                scope.accountId(), action, null, d.type(), d.amount().setScale(2, RoundingMode.UNNECESSARY),
                bounded(d.description(), 160), d.category(), d.date(), bounded(d.merchant(), 100),
                bounded(d.payment(), 50), bounded(d.note(), 500), bounded(d.tags(), 200), image,
                d.refundOf(), image != null);
    }

    private static String bounded(String text, int max) {
        if (text == null || text.isBlank()) return null;
        if (text.length() > max || text.indexOf(0) >= 0) throw new IllegalArgumentException("请检查账目字段长度和内容");
        return text.strip();
    }

    private static String validateReceipt(String uri) {
        if (uri == null || uri.isBlank()) return null;
        String message = "凭证需为不超过 1 MB 的 JPEG 或 PNG 图片";
        boolean png = uri.startsWith("data:image/png;base64,");
        if ((!png && !uri.startsWith("data:image/jpeg;base64,")) || uri.length() > 1_398_130) {
            throw new IllegalArgumentException(message);
        }
        try {
            byte[] bytes = Base64.getDecoder().decode(uri.substring(uri.indexOf(',') + 1));
            byte[] signature = HexFormat.of().parseHex(png ? "89504e470d0a1a0a" : "ffd8ff");
            if (bytes.length <= 1_048_576 && Arrays.equals(signature, Arrays.copyOf(bytes, signature.length))) {
                return uri;
            }
        } catch (IllegalArgumentException ignored) {
            // Reject malformed image data without logging the submitted payload.
        }
        throw new IllegalArgumentException(message);
    }
}
