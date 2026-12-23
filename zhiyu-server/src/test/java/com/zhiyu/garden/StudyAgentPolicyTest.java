package com.zhiyu.garden;

import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StudyAgentPolicyTest {
    private static final List<GardenChatController.Message> HISTORY=List.of(new GardenChatController.Message("user","合成测试：复习资料太多"));
    private StudyAgentPolicy.Plan plan(String text, String id, String status, Integer score, String feedback) {
        return StudyAgentPolicy.decide(text,HISTORY,List.of(new StudyAgentPolicy.Feedback(id,status,score,feedback)));
    }
    @Test void firstTurnClarifiesAndSecondTurnRecommendsExactlyOneAction() {
        var first=StudyAgentPolicy.decide("我要复习",List.of(),List.of());
        assertEquals("CLARIFY",first.phase());assertTrue(first.activities().isEmpty());
        var next=StudyAgentPolicy.decide("资料太多",HISTORY,List.of());
        assertEquals("RECOMMEND",next.phase());assertEquals(1,next.activities().size());
        assertEquals("exam_outline",next.action().id());assertFalse(next.reason().isBlank());
        assertFalse(next.guidance().contains(next.action().instructions()));
    }
    @Test void missingMaterialsAndCompletedPreparationLimitBothPaths() {
        for (String input : List.of("已经摊开的物理讲义，没有目录，还剩两分钟", "我手上的笔记已经摊开了，没有目录，有两分钟", "已翻开课本，找不到章节目录，只有两分钟")) {
            var plan = StudyAgentPolicy.decide(input, HISTORY, List.of());
            assertEquals("exam_paragraph", plan.action().id());
            assertEquals(plan.activities(), plan.candidates(3));
        }
        var blocked = StudyAgentPolicy.decide("已经打开讲义，没有目录，只有一分钟", HISTORY, List.of());
        assertNull(blocked.action());
        assertTrue(StudyAgentPolicy.decide("我想把资料打开，只有一分钟", HISTORY, List.of()).options().stream()
            .anyMatch(a -> a.id().equals("exam_open")));
        assertTrue(blocked.candidates(3).isEmpty());
        assertTrue(StudyAgentPolicy.decide("担心学不会，没带试卷", HISTORY, List.of()).options().stream()
            .noneMatch(a -> a.id().equals("exam_question")));
        assertFalse(StudyAgentPolicy.addsReadingToPreparation("exam_open", "不用读第一段，打开就可以停下来。"));
        assertTrue(StudyAgentPolicy.addsReadingToPreparation("exam_open", "先把书打开，开始读第一段就可以。"));
    }
    @Test void difficultActionsStepDownAndTheSmallestActionDoesNotLoop() {
        assertEquals("exam_outline",plan("继续","exam_paragraph","SKIPPED",null,"TOO_HARD").action().id());
        assertEquals("exam_open",plan("继续","exam_outline","SKIPPED",null,"TOO_HARD").action().id());
        var smallest=plan("继续","exam_open","SKIPPED",null,"TOO_HARD");
        assertNull(smallest.action());assertEquals("CLARIFY",smallest.phase());
    }
    @Test void easierRequestConstrainsBothRecommendationAndSearchBeforeAnyTaskExists() {
        var history = new ArrayList<>(HISTORY);
        history.add(new GardenChatController.Message("assistant", "建议看目录", "exam_outline"));
        String request = "这一步太难了，能更简单一点吗？";
        var plan = StudyAgentPolicy.decide(request, history, List.of());
        assertEquals("exam_open", plan.action().id());
        assertEquals(plan.activities(), StudyAgentPolicy.searchCandidates(request, history, List.of(), 3));
        history.add(new GardenChatController.Message("user", request));
        history.add(new GardenChatController.Message("assistant", "建议打开资料", "exam_open"));
        assertEquals("CLARIFY", StudyAgentPolicy.decide(request, history, List.of()).phase());
        assertTrue(StudyAgentPolicy.searchCandidates(request, history, List.of(), 3).isEmpty());
    }
    @Test void unhelpfulActionsAndLowScoresAreNotRepeated() {
        for(String id:List.of("exam_open","exam_outline","exam_paragraph","exam_question")) {
            assertNotEquals(id,plan("继续",id,"SKIPPED",null,"NOT_HELPFUL").action().id());
            assertNotEquals(id,plan("继续",id,"DONE",1,null).action().id());
        }
    }
    @Test void anotherMethodKeepsTheEasierRequestAndTimeLimitAcrossTurns() {
        var history = new ArrayList<>(HISTORY);
        history.add(new GardenChatController.Message("assistant", "建议读一段", "exam_paragraph"));
        history.add(new GardenChatController.Message("user", "太难了，最多一分钟"));
        history.add(new GardenChatController.Message("assistant", "看看目录", "exam_outline"));
        var plan = StudyAgentPolicy.decide("换一种方法", history, List.of());
        assertEquals("exam_open", plan.action().id());
        assertTrue(plan.reason().contains("1 分钟"));
        assertEquals(plan.activities(), StudyAgentPolicy.searchCandidates("换一种方法", history, List.of(), 3));
        history.add(new GardenChatController.Message("user", "换一种方法"));
        history.add(new GardenChatController.Message("assistant", "只打开", "exam_open"));
        assertTrue(StudyAgentPolicy.searchCandidates("现在有三分钟，换一种", history, List.of(), 3).isEmpty());
    }
    @Test void latestFeedbackLimitsToolsAndNamesOnlyTheCatalogAction() {
        var difficult = List.of(new StudyAgentPolicy.Feedback("exam_outline","SKIPPED",null,"TOO_HARD"));
        var plan = StudyAgentPolicy.decide("复习", HISTORY, difficult);
        assertTrue(plan.reason().contains("打开资料，只看复习目录"));
        assertEquals(plan.activities(), StudyAgentPolicy.searchCandidates("复习", HISTORY, difficult, 3));
        var changed = List.of(new StudyAgentPolicy.Feedback("exam_outline","DONE",4,null), difficult.getFirst());
        var repeat = StudyAgentPolicy.decide("还是上次，再做一次", HISTORY, changed);
        assertTrue(repeat.reason().contains("4/5"));
        assertEquals("exam_outline", repeat.action().id());
        assertEquals(repeat.activities(), StudyAgentPolicy.searchCandidates("还是上次，再做一次", HISTORY, changed, 3));
        assertTrue(StudyAgentPolicy.searchCandidates("担心学不会", HISTORY, changed, 1).stream()
            .allMatch(activity -> activity.minutes() <= 1));
    }
    @Test void exhaustedCatalogAsksRatherThanRecyclingUnhelpfulActions() {
        var feedback=ActivityCatalog.STUDY.stream().map(a->new StudyAgentPolicy.Feedback(a.id(),"SKIPPED",null,"NOT_HELPFUL")).toList();
        var result=StudyAgentPolicy.decide("继续",HISTORY,feedback);
        assertEquals("CLARIFY",result.phase());assertTrue(result.activities().isEmpty());
    }
    @Test void completionAndScoresDoNotAutomaticallyIncreaseEffortOrClaimBenefit() {
        for(Integer score:new Integer[]{null,3,4,5}) {
            var result=plan("继续","exam_open","DONE",score,null);
            assertEquals("exam_open",result.action().id());
            assertFalse(result.guidance().contains("治愈"));
            if(score==null) assertTrue(result.reason().contains("不推断效果"));
        }
    }
    @Test void ordinarySkipAsksWithoutInferringCauseAndOffersAnAlternative() {
        var feedback=List.of(new StudyAgentPolicy.Feedback("exam_outline","SKIPPED",null,null));
        assertTrue(StudyAgentPolicy.decide("复习",List.of(),feedback).guidance().contains("不会猜测原因"));
        var result=StudyAgentPolicy.decide("换个起点",HISTORY,feedback);
        assertNotEquals("exam_outline",result.action().id());
        assertFalse(result.guidance().contains("懒惰"));
    }
    @Test void refusalPausesAndLatestBlockerAndTimeBudgetWin() {
        assertEquals("PAUSE",StudyAgentPolicy.decide("想先休息",HISTORY,List.of()).phase());
        assertEquals("exam_question",StudyAgentPolicy.decide("主要担心学不会",HISTORY,List.of()).action().id());
        assertEquals(1,StudyAgentPolicy.decide("担心学不会，只有1分钟",HISTORY,List.of()).action().minutes());
        var history=List.of(new GardenChatController.Message("user","我只有一分钟"));
        assertEquals(1,StudyAgentPolicy.decide("担心学不会",history,List.of()).action().minutes());
    }
    @Test void feedbackIsBoundedRecentTypedAndIgnoresCustomAndBrokenRecords() {
        Instant now=Instant.parse("2026-10-23T00:00:00Z"); var garden=new GardenState();
        for(int i=0;i<12;i++) { var t=new GardenState.Task();t.activityId="exam_open";t.status="DONE";t.completedAt=now.minusSeconds(i).toString();garden.tasks.add(t); }
        var custom=new GardenState.Task();custom.status="DONE";custom.completedAt=now.toString();garden.tasks.add(custom);
        var old=new GardenState.Task();old.activityId="exam_question";old.status="DONE";old.completedAt=now.minus(Duration.ofDays(8)).toString();garden.tasks.add(old);
        var malformed=new GardenState.Task();malformed.activityId="exam_outline";malformed.status="DONE";garden.tasks.add(malformed);
        var future=new GardenState.Task();future.activityId="exam_question";future.status="DONE";future.completedAt=now.plusSeconds(10).toString();garden.tasks.add(future);
        var feedback=StudyAgentPolicy.recentFeedback(garden,now);
        assertEquals(8,feedback.size());assertTrue(feedback.stream().allMatch(f->f.activityId().equals("exam_open")));
    }
    @Test void newerHelpfulOutcomeSupersedesOldNegativeFeedback() {
        var feedback=List.of(new StudyAgentPolicy.Feedback("exam_outline","DONE",5,null),new StudyAgentPolicy.Feedback("exam_outline","SKIPPED",null,"NOT_HELPFUL"));
        assertEquals("exam_outline",StudyAgentPolicy.decide("还是上次，再做一次",HISTORY,feedback).action().id());
    }
    @Test void screenshotConversationChangesWithCurrentIntentDespitePastHighScore() {
        var feedback=List.of(new StudyAgentPolicy.Feedback("exam_outline","DONE",5,null));
        var history=new ArrayList<GardenChatController.Message>();
        var first=StudyAgentPolicy.decide("担心学不会",history,feedback);
        assertEquals("CLARIFY",first.phase());assertFalse(first.guidance().contains("你更像"));
        history.add(new GardenChatController.Message("user","担心学不会"));
        history.add(new GardenChatController.Message("assistant",first.guidance()));
        var second=StudyAgentPolicy.decide("不知道从哪里开始",history,feedback);
        assertNotEquals("exam_outline",second.action().id());
        history.add(new GardenChatController.Message("user","不知道从哪里开始"));
        history.add(new GardenChatController.Message("assistant",second.guidance(),second.action().id()));
        var urgent=StudyAgentPolicy.decide("我的事情太多了 再不做下去的话就来不及了",history,feedback);
        assertNotEquals(second.action().id(),urgent.action().id());assertTrue(urgent.guidance().contains("来不及"));
        history.add(new GardenChatController.Message("user","事情太多，来不及"));
        history.add(new GardenChatController.Message("assistant",urgent.guidance(),urgent.action().id()));
        var other=StudyAgentPolicy.decide("没有别的办法吗",history,feedback);
        assertNotEquals(urgent.action().id(),other.action().id());assertNotEquals(second.action().id(),other.action().id());
        assertTrue(other.guidance().contains("换"));
    }
    @Test void alternativesEventuallyClarifyInsteadOfCyclingAndRespectTime() {
        var history=new ArrayList<GardenChatController.Message>(HISTORY);
        var ids=new HashSet<String>();
        for(int i=0;i<4;i++) {
            var result=StudyAgentPolicy.decide("没有别的办法吗",history,List.of());
            assertEquals("RECOMMEND",result.phase());assertTrue(ids.add(result.action().id()));
            history.add(new GardenChatController.Message("user","没有别的办法吗"));
            history.add(new GardenChatController.Message("assistant",result.guidance(),result.action().id()));
        }
        assertTrue(StudyAgentPolicy.decide("没有别的办法吗",history,List.of()).activities().isEmpty());
        var limited=List.of(new GardenChatController.Message("user","只有一分钟"),new GardenChatController.Message("assistant","起点","exam_outline"));
        assertEquals("exam_open",StudyAgentPolicy.decide("换个办法",limited,List.of()).action().id());
    }
    @Test void currentFearOutranksOldSuccessAndRejectedActionStaysExcluded() {
        var feedback=List.of(new StudyAgentPolicy.Feedback("exam_outline","DONE",5,null));
        assertEquals("exam_question",StudyAgentPolicy.decide("担心学不会",HISTORY,feedback).action().id());
        var history=List.of(new GardenChatController.Message("user","复习"),new GardenChatController.Message("assistant","方案","exam_question"),
            new GardenChatController.Message("user","换一个"),new GardenChatController.Message("assistant","新方案","exam_paragraph"));
        assertNotEquals("exam_question",StudyAgentPolicy.decide("担心学不会",history,feedback).action().id());
    }
    @Test void lastHelpfulActionIsDistinctFromTheCardJustShown() {
        var history = new ArrayList<>(HISTORY);
        history.add(new GardenChatController.Message("assistant", "刚展示", "exam_question"));
        var ratings = List.of(new StudyAgentPolicy.Feedback("exam_outline","DONE",4,null),
            new StudyAgentPolicy.Feedback("exam_outline","SKIPPED",null,"TOO_HARD"));
        var repeat = StudyAgentPolicy.decide("上次有帮助，想再试一次", history, ratings);
        assertEquals("exam_outline", repeat.action().id());
        assertTrue(repeat.reason().contains("4/5"));
        assertEquals(repeat.activities(), repeat.options());
        var shown = StudyAgentPolicy.decide("就做刚才那个", history, ratings);
        assertEquals("exam_question", shown.action().id());
        assertFalse(shown.reason().contains("4/5"));
        assertEquals("CLARIFY", StudyAgentPolicy.decide("上次有帮助，再来一次", history, List.of()).phase());
        assertEquals("CLARIFY", StudyAgentPolicy.decide("还是上次，只有一分钟", HISTORY,
            List.of(new StudyAgentPolicy.Feedback("exam_question","DONE",5,null))).phase());
    }
    @Test void newerLowScoreBlocksOlderSuccessEvenWhenAnotherActionWasRatedLast() {
        var ratings = List.of(new StudyAgentPolicy.Feedback("exam_question","DONE",3,null),
            new StudyAgentPolicy.Feedback("exam_outline","DONE",1,null),
            new StudyAgentPolicy.Feedback("exam_outline","DONE",5,null));
        var result = StudyAgentPolicy.decide("之前有帮助的再做一次", HISTORY, ratings);
        assertEquals("CLARIFY", result.phase());
        assertTrue(result.options().isEmpty());
        var next = StudyAgentPolicy.decide("资料太多", HISTORY, ratings);
        assertTrue(next.reason().contains("资料太多"));
        assertTrue(next.reason().contains("打开资料，只看复习目录"));
        assertFalse(next.reason().contains("5/5"));
    }
    @Test void shortDifficultyRequestStaysBindingWhenChangingMethods() {
        var history = new ArrayList<>(HISTORY);
        history.add(new GardenChatController.Message("assistant","读一段","exam_paragraph"));
        history.add(new GardenChatController.Message("user","太难"));
        history.add(new GardenChatController.Message("assistant","看目录","exam_outline"));
        var changed = StudyAgentPolicy.decide("换方法", history, List.of());
        assertEquals("exam_open", changed.action().id());
        assertEquals(changed.activities(), changed.options());
        assertTrue(changed.reason().contains("避开"));
    }
}
