package com.zhiyu.garden;

import java.time.*;
import java.util.*;

/** Bounded, explainable rules; not a learned profile or a clinical assessment. */
final class StudyAgentPolicy {
    private StudyAgentPolicy() {}
    private static final List<String> EFFORT = List.of("exam_open", "exam_outline", "exam_paragraph", "exam_question");
    record Feedback(String activityId, String status, Integer helpfulScore, String feedback) {}
    record Plan(String phase, ActivityCatalog.Activity action, String guidance, String reason,
                List<ActivityCatalog.Activity> options, String constraints) {
        Plan(String phase, ActivityCatalog.Activity action, String guidance, String reason) {
            this(phase, action, guidance, reason, action == null ? List.of() : List.of(action), "");
        }
        Plan(String phase, ActivityCatalog.Activity action, String guidance) { this(phase, action, guidance, ""); }
        List<ActivityCatalog.Activity> activities() { return action == null ? List.of() : List.of(action); }
        String reasonFor(ActivityCatalog.Activity selected) {
            return selected == null ? reason : constraints + actionReason(selected);
        }
        List<ActivityCatalog.Activity> candidates(int minutes) {
            int ceiling = minutes <= 0 ? 3 : Math.min(minutes, 3);
            return options.stream().filter(a -> a.minutes() <= ceiling).limit(3).toList();
        }
    }

    // Only catalog study actions, within seven rolling days; no task titles, notes or identity.
    static List<Feedback> recentFeedback(GardenState garden, Instant now) {
        record Ended(GardenState.Task task, Instant time, int index) {}
        List<Ended> ended = new ArrayList<>();
        for (int i = 0; i < garden.tasks.size(); i++) {
            var task = garden.tasks.get(i);
            if (task.activityId == null || !EFFORT.contains(task.activityId) || !("DONE".equals(task.status) || "SKIPPED".equals(task.status))) continue;
            try {
                Instant time = Instant.parse(task.completedAt);
                if (!time.isBefore(now.minus(Duration.ofDays(7))) && !time.isAfter(now)) ended.add(new Ended(task, time, i));
            } catch (DateTimeException | NullPointerException ignored) { /* Older incomplete records are not evidence. */ }
        }
        return ended.stream().sorted(Comparator.comparing(Ended::time).thenComparingInt(Ended::index).reversed()).limit(8)
            .map(e -> new Feedback(e.task.activityId, e.task.status,
                "DONE".equals(e.task.status) && e.task.helpfulScore != null && e.task.helpfulScore >= 1 && e.task.helpfulScore <= 5 ? e.task.helpfulScore : null,
                Set.of("TOO_HARD", "NOT_HELPFUL").contains(Objects.toString(e.task.feedback, "")) ? e.task.feedback : null)).toList();
    }

    static Plan decide(String text, List<GardenChatController.Message> history, List<Feedback> feedback) {
        if (text.matches("(?s).*(先不安排|不想做任务|不要推荐|不需要建议|不想复习|想先休息|想休息|暂时不做|先不做|不想做了|先不加入|先停一下).*"))
            return new Plan("PAUSE", null, "可以，先不安排任务。等你想继续时再说，不会自动添加任务。");
        if (text.matches("(?s).*(什么是|为什么|解释一下|介绍一下|讲讲).*(执行意图|灾难化|自我关怀|间隔重复|提取练习|番茄钟|费曼|完美主义|学习方法).*"))
            return new Plan("EXPLAIN", null, "本轮没有通过引用校验的知识说明。你可以继续描述具体的复习困难，我能帮你找一个起点。", "");
        Feedback latest = feedback.isEmpty() ? null : feedback.getFirst();
        String currentBlocker = blocker(text);
        String contextBlocker = currentBlocker;
        if (contextBlocker.isEmpty()) {
            for (int i = history.size() - 1; i >= 0; i--) {
                var message = history.get(i);
                if (message.role().equals("user") && !blocker(message.text()).isEmpty()) {
                    contextBlocker = blocker(message.text()); break;
                }
            }
        }
        boolean change = wantsAlternative(text);
        boolean repeat = !change && !wantsSimpler(text)
            && text.matches("(?s).*(再做一次|再来一次|再试一次|还是上次|继续上次|就做刚才|重复刚才).*");
        List<String> shown = shownActions(history);
        String previous = shown.isEmpty() ? null : shown.getLast();
        boolean simpler = previous != null && wantsSimpler(text);
        boolean clarified = history.stream().anyMatch(message -> message.role().equals("user"));
        if (!clarified) {
            String question = switch (currentBlocker) {
                case "FEAR" -> "是某一章的概念没弄懂，还是一看到题就不知道怎么下手？";
                case "URGENT" -> "这些事里，哪一项最先到截止时间？";
                case "OVERWHELMED", "START" -> "你现在要复习哪门课，手边有哪些资料？";
                case "TIRED" -> "你想先休息一下，还是找一个不用费太多精力的起点？";
                default -> latest != null && "SKIPPED".equals(latest.status()) && latest.feedback() == null
                    ? "你上次选择了跳过，我不会猜测原因。这次想换个起点，还是先聊聊哪里卡住了？"
                    : "你更像是不知道从哪里开始，还是担心学不会？说说现在最让你卡住的一件事就好。";
            };
            return new Plan("CLARIFY", null, question);
        }
        List<String> ranking = switch (contextBlocker) {
            case "FEAR" -> List.of("exam_question", "exam_paragraph", "exam_outline", "exam_open");
            case "URGENT" -> List.of("exam_paragraph", "exam_question", "exam_outline", "exam_open");
            case "OVERWHELMED", "START" -> List.of("exam_outline", "exam_paragraph", "exam_question", "exam_open");
            case "TIRED" -> List.of("exam_open", "exam_outline", "exam_paragraph", "exam_question");
            default -> List.of("exam_paragraph", "exam_outline", "exam_question", "exam_open");
        };
        Map<String, Feedback> latestByAction = new LinkedHashMap<>();
        feedback.forEach(item -> latestByAction.putIfAbsent(item.activityId(), item));
        Set<String> avoid = new HashSet<>();
        // Use current, explicit material constraints for both local and cloud choices.
        if (text.matches("(?s).*(没有|找不到|不带|没有提供|无)(复习|章节|课程)?目录.*")) avoid.add("exam_outline");
        if (text.matches("(?s).*(没有|找不到|没带)(练习题|习题|错题|试卷|题目|题可读).*")) avoid.add("exam_question");
        if (text.matches("(?s).*(已(?:经)?(?:打开|翻开|摊开)(?:了|的)?[一-龥]{0,5}(?:书|课本|讲义|资料|笔记)|(?:书|课本|讲义|资料|笔记)(?:(?:都|已经|早就|已)(?:打开|翻开|摊开)|(?:打开|翻开|摊开)了)).*"))
            avoid.add("exam_open");
        int effortCeiling = EFFORT.size();
        String lastShown = null;
        for (var message : history) {
            if (message.role().equals("assistant")) {
                var ids = shownActions(List.of(message));
                if (!ids.isEmpty()) lastShown = ids.getLast();
            } else if (lastShown != null) {
                if (wantsAlternative(message.text()) || wantsSimpler(message.text())) avoid.add(lastShown);
                if (wantsSimpler(message.text())) effortCeiling = Math.min(effortCeiling, EFFORT.indexOf(lastShown));
            }
        }
        boolean earlierReduction = effortCeiling < EFFORT.size();
        // Feedback arrives newest first. A newer outcome for an action supersedes its old rating.
        latestByAction.values().stream().filter(item -> unhelpful(item) || "TOO_HARD".equals(item.feedback()))
            .forEach(item -> avoid.add(item.activityId()));
        if (latest != null) {
            if ("TOO_HARD".equals(latest.feedback())) effortCeiling = Math.min(effortCeiling, EFFORT.indexOf(latest.activityId()));
            else if ("SKIPPED".equals(latest.status())) avoid.add(latest.activityId());
            // Completion alone never dictates the next action. No implicit escalation without a new blocker.
            else if (!unhelpful(latest) && currentBlocker.isEmpty() && !repeat) effortCeiling = Math.min(effortCeiling, EFFORT.indexOf(latest.activityId()) + 1);
        }
        // Chat metadata is only a preference hint; it never authorizes task writes or supplies task outcomes.
        if (simpler) effortCeiling = Math.min(effortCeiling, EFFORT.indexOf(previous));
        if (change || simpler) avoid.addAll(shown);
        else if (!repeat && previous != null) avoid.add(previous);
        var filters = KnowledgeBase.userFilters(history, text);
        Integer requested = filters.timeLimit();
        int budget = requested == null ? 0 : requested;
        final int minutes = budget == 0 ? 3 : budget;
        final int ceiling = effortCeiling;
        List<ActivityCatalog.Activity> eligible = ranking.stream()
            .filter(id -> !avoid.contains(id) && EFFORT.indexOf(id) < ceiling)
            .map(StudyAgentPolicy::activity)
            .filter(a -> a.minutes() <= minutes).toList();
        // “刚才” refers to a card. “上次” requires an actual outcome, never an assistant message.
        String repeatId = null;
        if (repeat) {
            var target = repeatTarget(text, previous, latestByAction);
            if (target == null) return new Plan("CLARIFY", null,
                "我还不能确定你想重复哪一步。可以说说眼前的卡点和能用的时间，我再帮你选。");
            if (eligible.stream().noneMatch(a -> a.id().equals(target))) return new Plan("CLARIFY", null,
                "这一步和当前的限制或反馈有冲突。想换个方法，还是先停一下？");
            repeatId = target;
        }
        if (eligible.isEmpty() && (simpler || earlierReduction)) return new Plan("CLARIFY", null,
            "暂时没有更轻的步骤了。可以先停一下，或者告诉我，刚才哪一步最费力？");
        if (eligible.isEmpty()) return new Plan("CLARIFY", null, change
            ? "这几种小行动都没对上你的需要，我先不重复推了。是步骤本身不适合，还是你更需要把眼前的事情排个先后？"
            : "现有的小行动可能仍然太费力，我先不增加任务。你更想调整哪一步，还是先暂停？");
        String completedId = latest != null && "DONE".equals(latest.status()) ? latest.activityId() : null;
        var action = repeat ? activity(repeatId)
            : eligible.stream().filter(a -> !a.id().equals(completedId)).findFirst().orElse(eligible.getFirst());
        String constraints = switch (contextBlocker) {
            case "URGENT" -> "担心来不及，可以先做一小步。";
            case "FEAR" -> "担心学不会时，先把目标放在接触材料上。";
            case "OVERWHELMED" -> "资料太多或任务太大时，先缩小范围。";
            case "START" -> "不知道从哪里开始时，先定一个起点。";
            case "TIRED" -> "精力有限时，做一步就可以停。";
            default -> "";
        };
        if (simpler) constraints += "你觉得上一步太难，这次少做一点。";
        else if (earlierReduction) constraints += "保留刚才降低难度的要求。";
        if (change && !shown.isEmpty()) constraints += "这次避开刚才展示过的方案。";
        if (repeat) {
            Feedback outcome = latestByAction.get(repeatId);
            if (outcome != null && outcome.helpfulScore() != null)
                constraints += "你想再试一次，这项行动最近的帮助评分是 " + outcome.helpfulScore() + "/5。";
            else constraints += "按你的要求，再试这一步。";
        } else {
            constraints += feedbackReason(latest, latestByAction.get(ranking.getFirst()));
        }
        if (filters.scene() != null) constraints += switch (filters.scene()) {
            case "dormitory" -> "按宿舍场景筛选。";
            case "library" -> "按图书馆场景筛选。";
            case "classroom" -> "按教室场景筛选。";
            default -> "";
        };
        if (filters.cognitiveLoad() != null && !simpler && !earlierReduction) constraints += "优先减轻阅读负担。";
        if (budget > 0) constraints += "这一步在你愿意花的 " + budget + " 分钟内。";
        String guidance;
        if (simpler) guidance = "那就再缩小一步。看看这个起点合不合适，随时可以停下。";
        else if (change) guidance = variant(history, "可以换。刚才那条先放下，这次从另一种方式切入。", "有，我们换个起点，不继续重复刚才那条。");
        else guidance = switch (contextBlocker) {
            case "URGENT" -> variant(history, "你担心的是来不及，而不只是打不开资料。这次把起点落到具体内容上，不要求一次处理完所有事。",
                "事情堆在一起时，每一件都像在催你。我们先让眼前这一小步具体一点，再看是否适合继续。");
            case "FEAR" -> variant(history, "担心学不会时，一开始就要求自己做对，会让起步更难。眼前这一步不需要证明自己会了。",
                "我们先把“必须学会”的要求放轻一点。可以接触熟悉的材料，做完这一小步再决定是否继续。");
            case "OVERWHELMED", "START" -> variant(history, "资料多的时候，选起点本身就很费劲。这次只圈定一个小范围，不把整门课都压到现在。",
                "先不用解决整份复习计划。把面前的范围缩小一点，看看这个起点是否合适。");
            case "TIRED" -> "现在精力不多，就别把起步定得太重。这个步骤做完可以停，你也可以选择先休息。";
            default -> variant(history, "这次先留一个具体的小起点。做不做、是否继续，都由你决定。", "我们可以从眼前这一小步试起，不要求接着完成一整章。");
        };
        // Use exactly the same eligible set for local guidance, retrieval and tool proposals.
        var options = new ArrayList<ActivityCatalog.Activity>();
        options.add(action);
        if (!repeat) {
            ActivityCatalog.STUDY.stream().filter(eligible::contains)
                .filter(a -> !a.equals(action) && !shown.contains(a.id())).forEach(options::add);
        }
        return new Plan("RECOMMEND", action, guidance, constraints + actionReason(action), List.copyOf(options), constraints);
    }

    static List<ActivityCatalog.Activity> searchCandidates(String text, List<GardenChatController.Message> history, List<Feedback> feedback, int minutes) {
        return decide(text, history, feedback).candidates(minutes);
    }

    private static String repeatTarget(String text, String previous, Map<String, Feedback> outcomes) {
        if (text.contains("刚才")) return previous;
        if (text.contains("有帮助") || text.contains("有效果")) {
            return outcomes.values().stream().filter(f -> "DONE".equals(f.status())
                    && f.helpfulScore() != null && f.helpfulScore() >= 4)
                .map(Feedback::activityId).findFirst().orElse(null);
        }
        if (previous != null && !text.contains("上次") && !text.contains("之前")) return previous;
        return outcomes.values().stream().filter(f -> "DONE".equals(f.status()))
            .map(Feedback::activityId).findFirst().orElse(null);
    }

    private static String feedbackReason(Feedback latest, Feedback preferred) {
        if (latest == null) return "";
        if ("TOO_HARD".equals(latest.feedback()))
            return "上次你觉得「" + activity(latest.activityId()).title() + "」太难，这次降低门槛。";
        if (preferred != null && (unhelpful(preferred) || "TOO_HARD".equals(preferred.feedback())))
            return "根据近期反馈，这次避开「" + activity(preferred.activityId()).title() + "」。";
        if (unhelpful(latest)) return "根据上次的反馈，这次避开「" + activity(latest.activityId()).title() + "」。";
        if ("SKIPPED".equals(latest.status())) return "上次跳过的原因不作推断，这次先换个起点。";
        if (latest.helpfulScore() == null) return "上次完成但未评分，不推断效果。";
        return "";
    }

    private static ActivityCatalog.Activity activity(String id) {
        return ActivityCatalog.STUDY.stream().filter(a -> a.id().equals(id)).findFirst().orElseThrow();
    }

    private static String actionReason(ActivityCatalog.Activity action) {
        return switch (action.id()) {
            case "exam_open" -> "只做到打开资料就停，不要求马上阅读，准备动作也可以是这次的起点。";
            case "exam_outline" -> "先从目录里定位一个小节，缩小需要面对的范围。";
            case "exam_question" -> "用一道熟悉题找回切入点，只读题干和条件，不要求解完。";
            default -> "直接接触一小段内容，让这次开始落在具体材料上，不要求读完整章。";
        };
    }

    private static String variant(List<GardenChatController.Message> history, String first, String second) {
        String previousText = history.stream().filter(m -> m.role().equals("assistant")).reduce((a,b) -> b).map(GardenChatController.Message::text).orElse("");
        return previousText.equals(first) ? second : first;
    }
    // Catch explicit extra instructions when the card promises that no reading is required.
    static boolean addsReadingToPreparation(String id, String reply) {
        if (!"exam_open".equals(id)) return false;
        for (String clause : reply.split("[，。！？；,!?\\n]")) {
            if (clause.matches(".*(?:不用|无需|不必|不要求|不需要|可以不|先不|不要).*")) continue;
            if (clause.matches(".*(?:读|看|圈出|标出)(?:一眼|一下|完|一看|一读)?(?:第?一(?:小|自然)?段|目录|小节|题目|已知条件).*")) return true;
        }
        return false;
    }
    private static boolean wantsSimpler(String text) {
        return text.contains("太难") || text.contains("更简单") || text.contains("再简单一点");
    }
    private static boolean wantsAlternative(String text) {
        return text.matches("(?s).*(别的办法|其他办法|其它办法|其他方法|换方法|换个|换一个|换一种|换种|不合适|没用|没有帮助|已经做过|做过了|不要这个|别再推荐|别重复).*");
    }
    private static List<String> shownActions(List<GardenChatController.Message> history) {
        List<String> shown = new ArrayList<>();
        for (var message : history) {
            if (!message.role().equals("assistant")) continue;
            if (message.activityId() != null && EFFORT.contains(message.activityId())) shown.add(message.activityId());
            // Compatibility with older pages that only sent the combined prose.
            else ActivityCatalog.STUDY.stream().filter(a -> message.text().contains(a.title())).findFirst().ifPresent(a -> shown.add(a.id()));
        }
        return shown;
    }
    private static String blocker(String text) {
        if (text.matches("(?s).*(来不及|赶不上|截止|到期|时间不够|做不完).*")) return "URGENT";
        if (text.matches("(?s).*(学不会|考不好|怕挂|担心.*成绩|害怕.*考试).*")) return "FEAR";
        if (text.matches("(?s).*(太多|太大|拆不开|任务多|内容多).*")) return "OVERWHELMED";
        if (text.matches("(?s).*(不知道从哪|不知从哪|没头绪|从哪里开始|从哪开始).*")) return "START";
        if (text.matches("(?s).*(累|困|没精神|注意力|专注).*")) return "TIRED";
        return "";
    }
    private static boolean unhelpful(Feedback item) {
        return "NOT_HELPFUL".equals(item.feedback()) || (item.helpfulScore() != null && item.helpfulScore() <= 2);
    }
}
