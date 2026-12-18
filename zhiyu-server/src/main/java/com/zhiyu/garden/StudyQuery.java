package com.zhiyu.garden;

import java.util.List;
import java.util.regex.Pattern;

/** Local vocabulary for Chinese study queries. Expansion never supplies filter values or evidence. */
final class StudyQuery {
    private StudyQuery() {}
    private static final int MAX_LENGTH = 1000;

    private record Topic(Pattern context, Pattern intent, String vocabulary) {
        Topic(String context, String intent, String vocabulary) {
            this(Pattern.compile(context), Pattern.compile(intent), vocabulary);
        }

        boolean matches(String text) {
            return context.matcher(text).find() && intent.matcher(text).find();
        }
    }

    // Require two kinds of cues. A location, time limit or vague feeling alone is not a study intent.
    private static final List<Topic> TOPICS = List.of(
        new Topic("地铁|公交|通勤|坐车|车厢|巴士|轻轨", "背书|背单词|刷题|看书|复习|回忆|公式|学习|讲义|看资料|复盘",
            "通勤 碎片时间 安全"),
        new Topic("(?:[几多两二三四五六七八九十2-9]|[1-9][0-9])(?:门|科)|各科|连考|几场考试",
            "先后|先复习|先学|先看|最先|先准备|哪门|哪一门|哪科|哪一科|优先|取舍|排序", "多门考试 优先顺序 取舍"),
        new Topic("同学|别人|同伴|同桌|室友|旁人", "落后|比我|进度|赶不上|差距|都学完|追不上|来不及|比不过|学得快",
            "同伴比较 进度 落后"),
        new Topic("学习|复习|努力|进度|目标|计划|任务|学了|做了", "白费|白忙|白学|白做|全白|毫无意义|等于没|全完了",
            "非黑即白 全有或全无 没完成目标"),
        new Topic("背书|背诵|课本|阅读|教材|记忆|复习", "从头|第一页|反复读|来回读|一遍遍|重新读|反复看",
            "重读 提取练习 熟悉感"),
        new Topic("不想动脑|没力气|没精力|太难|轻松点|低负担|省力|更简单", "任务|复习|步骤|开始|起点|先做|一步|方法",
            "降低认知负担 减少步骤 打开资料"),
        new Topic("资料|教材|笔记|讲义|复习|功课|试卷|课件", "缩小|最小|小一点|开个头|从哪.{0,2}开始|怎么开始|如何开始",
            "最小起点 小步开始 复习启动"),
        new Topic("考试|小测|测验|开考|考前|期末考", "马上|快要|就要|剩.{0,3}分钟|只有.{0,3}分钟|来不及|临近",
            "考前短时间 复习启动 选择重点")
    );

    static String bounded(String text) {
        return text == null ? "" : text.substring(0, Math.min(MAX_LENGTH, text.length()));
    }

    static String expand(String text) {
        String query = bounded(text);
        if (query.isBlank()) return query;
        for (var topic : TOPICS) {
            if (topic.matches(query)) {
                String expanded = query + " " + topic.vocabulary();
                return expanded.length() <= MAX_LENGTH ? expanded : query;
            }
        }
        return query;
    }
}
