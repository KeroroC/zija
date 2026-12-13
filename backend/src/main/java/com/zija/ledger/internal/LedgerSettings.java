package com.zija.ledger.internal;

import com.zija.ledger.internal.persistence.LedgerMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
class LedgerSettings {
    private static final List<String> PRESETS = List.of(
            "饮食 早餐 午餐 晚餐 外卖 咖啡 零食 水果 买菜",
            "交通 公交 地铁 打车 加油 停车 高铁 机票",
            "日用 百货 洗护 清洁 生活用品",
            "居住 房租 房贷 水电 燃气 物业 维修",
            "购物 服饰 鞋包 数码 家电 家具",
            "娱乐 游戏 电影 旅游 会员订阅",
            "医疗 药品 门诊 住院 体检",
            "教育 书籍 课程 培训",
            "人情 礼物 红包 聚会 随礼",
            "家庭 育儿 养老 宠物",
            "通讯 话费 宽带",
            "其他 其他支出",
            "收入 工资 奖金 兼职 投资收益 红包 其他收入"
    );
    private final LedgerMapper mapper;

    LedgerSettings(LedgerMapper mapper) {
        this.mapper = mapper;
    }

    record Preferences(String defaultBook, List<String> categories, Map<String, String> rules) {}
    record Change(String book, String defaultBook, String category, String description, String correction) {}

    static String checkBook(String book) {
        if (!"SHARED".equals(book) && !"PERSONAL".equals(book)) {
            throw new IllegalArgumentException("请选择个人或家庭共享账本");
        }
        return book;
    }

    Preferences load(LedgerScope scope, String book) {
        var categories = new LinkedHashSet<String>();
        for (String preset : PRESETS) {
            String[] parts = preset.split(" ");
            categories.add(parts[0]);
            for (int i = 1; i < parts.length; i++) {
                categories.add(parts[0] + "/" + parts[i]);
            }
        }
        var rules = new LinkedHashMap<String, String>();
        String preferred = "PERSONAL";
        for (var row : mapper.settings(scope, checkBook(book))) {
            switch (row.kind()) {
                case "DEFAULT" -> preferred = row.value();
                case "RULE" -> rules.put(row.name(), row.value());
                case "CATEGORY" -> {
                    categories.add(row.name().split("/")[0]);
                    categories.add(row.name());
                }
            }
        }
        return new Preferences(preferred, List.copyOf(categories), rules);
    }

    @Transactional
    public void change(LedgerScope scope, Change change) {
        String book = checkBook(change.book());
        if (change.defaultBook() != null) {
            mapper.set(scope.householdId(), scope.accountId(), "ALL", "DEFAULT", "", checkBook(change.defaultBook()));
        }
        if (change.category() != null) {
            String path = change.category().strip();
            if (!path.matches("[^/\\p{Cntrl}]{1,40}(/[^/\\p{Cntrl}]{1,40})?")
                    || Arrays.stream(path.split("/")).anyMatch(s -> s.isBlank() || !s.equals(s.strip()))) {
                throw new IllegalArgumentException("分类最多两级，每级 1 至 40 个字");
            }
            var target = book.equals("SHARED") ? scope.householdId() : scope.accountId();
            mapper.set(scope.householdId(), target, book, "CATEGORY", path, path);
        }
        if (change.correction() != null) {
            String name = Objects.toString(change.description(), "").strip();
            if (name.isEmpty() || name.length() > 160) throw new IllegalArgumentException("请填写有效摘要");
            if (change.correction().isEmpty()) {
                mapper.removeRule(scope, book, name);
            } else {
                correct(scope, book, name, change.correction());
            }
        }
    }

    void correct(LedgerScope scope, String book, String description, String category) {
        if (!load(scope, book).categories().contains(category)) throw new IllegalArgumentException("请选择现有分类");
        mapper.set(scope.householdId(), scope.accountId(), book, "RULE", description, category);
    }
}
