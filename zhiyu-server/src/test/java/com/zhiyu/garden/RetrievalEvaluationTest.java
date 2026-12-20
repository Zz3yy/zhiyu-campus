package com.zhiyu.garden;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.*;

/** Offline, synthetic retrieval fixtures. No cloud model, database, or live garden data. */
class RetrievalEvaluationTest {
    private static final ObjectMapper JSON = new ObjectMapper()
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final Path OUTPUT = Path.of("target", "rag");
    private static final List<GardenChatController.Message> HISTORY =
        List.of(new GardenChatController.Message("user", "我想开始复习"));

    record Question(String id, String query) {}
    record Paraphrase(String query, List<String> topics) {
        boolean hit(List<String> ids) {
            return ids.stream().anyMatch(id -> topics.stream().anyMatch(id::startsWith));
        }
    }
    record ProbeResult(String query, List<String> original, List<String> candidate, boolean before, boolean after) {}
    record Prompt(Question question, KnowledgeBase.Filters filters, List<String> eligible) {}
    record Document(String id, String title, String content, String hash) {}
    record Worksheet(List<Prompt> prompts, List<Document> documents) {}
    record Label(String id, List<String> relevant, String reason) {}
    record Sheet(String version, String reviewer, String date, List<Label> labels) {}
    record Metrics(double recall1, double recall3, double mrr3, double ndcg3) {}
    record Row(String id, List<String> retrieved, Set<String> relevant, Metrics scores) {}
    record Report(int total, int scored, int relevantPairs, int emptyResults, int disagreements,
                  Metrics macro, List<Row> rows) {}
    enum Outcome { NO_REFERENCE, HIT, NO_LEXICAL_OVERLAP, OUTSIDE_TOP_THREE }
    record Diagnosis(String id, Outcome outcome, int relevant, int lexicalMatches, int hits) {}
    record Diagnostics(String version, List<Diagnosis> rows) {}
    record Summary(int hitQuestions, double hit3, int emptyResults, Metrics macro) {}
    record Ranking(List<String> top, Metrics metrics) {}
    record Comparison(String version, int total, int scored, Map<String, Summary> summaries,
                      Map<String, Map<String, Ranking>> rows) {}

    @Test void runOfflineEvaluation() throws Exception {
        String external = System.getProperty("rag.holdout");
        if (external == null) {
            assertNull(System.getProperty("rag.reviews"), "A holdout question file is required");
            run(Path.of("src/test/resources/rag/questions.jsonl"), OUTPUT, 32, System.getProperty("rag.labels"), false);
            return;
        }
        assertNull(System.getProperty("rag.labels"), "Never reuse development labels with a holdout");
        String labels = System.getProperty("rag.reviews");
        run(Path.of(external), Path.of("target", "holdout", labels == null ? "blind" : "scored"), 40, labels, labels == null);
    }

    private void run(Path questions, Path outputDir, int size, String directory, boolean blind) throws Exception {
        var provider = new DefaultListableBeanFactory().getBeanProvider(JdbcTemplate.class);
        var kb = new KnowledgeBase(provider, JSON);
        var approved = kb.catalog().stream().filter(c -> "APPROVED".equals(c.reviewStatus()))
            .map(KnowledgeBase.Citation::id).collect(Collectors.toSet());
        assertFalse(approved.isEmpty());
        var docs = kb.reviewQueue().stream().filter(d -> approved.contains(d.id()))
            .sorted(Comparator.comparing(KnowledgeBase.Document::id)).toList();
        List<Prompt> prompts = new ArrayList<>();
        Map<String, List<String>> ranks = new LinkedHashMap<>();
        Map<String, List<String>> bmRanks = new LinkedHashMap<>();
        Map<String, List<String>> original = new LinkedHashMap<>();
        Set<String> seen = new HashSet<>();
        Set<String> idsSeen = new HashSet<>();
        for (String line : Files.readAllLines(questions)) {
            var q = JSON.readValue(line, Question.class);
            assertTrue(q.id().matches("Q[0-9]+") && !q.query().isBlank() && seen.add(q.query()) && idsSeen.add(q.id()), q.id());
            var filters = KnowledgeBase.userFilters(HISTORY, q.query());
            var allowed = StudyAgentPolicy.searchCandidates(q.query(), HISTORY, List.of(), 3).stream()
                .map(ActivityCatalog.Activity::id).collect(Collectors.toSet());
            var pool = docs.stream().filter(filters::accepts)
                .filter(d -> d.activityId().isEmpty() || allowed.contains(d.activityId()))
                .toList();
            var eligible = pool.stream().map(KnowledgeBase.Document::id).toList();
            prompts.add(new Prompt(q, filters, eligible));
            if (blind) continue;
            String query = GardenChatController.sanitize(q.query());
            var lexical = topBm25(KnowledgeBase.bm25(query, pool));
            assertTrue(eligible.containsAll(lexical), q.id());
            bmRanks.put(q.id(), lexical);
            var result = kb.search(query, allowed, filters);
            assertEquals("memory-hybrid", result.mode());
            assertTrue(Set.of("MATCHED", "NO_MATCH").contains(result.status()), q.id());
            var ids = result.citations().stream().map(KnowledgeBase.Citation::id).toList();
            assertTrue(eligible.containsAll(ids) && ids.size() <= 3 && new HashSet<>(ids).size() == ids.size(), q.id());
            assertNull(ranks.put(q.id(), ids), "Duplicate question ID");
            var baseline = kb.searchLiteral(query, allowed, filters);
            var prior = baseline.citations().stream().map(KnowledgeBase.Citation::id).toList();
            assertTrue(eligible.containsAll(prior) && prior.size() <= 3 && new HashSet<>(prior).size() == prior.size(), q.id());
            assertEquals(lexical.isEmpty(), prior.isEmpty(), q.id());
            assertTrue(Set.of("MATCHED", "NO_MATCH").contains(baseline.status()), q.id());
            original.put(q.id(), prior);
        }
        assertEquals(size, prompts.size());
        var worksheet = new Worksheet(prompts, docs.stream()
            .map(d -> new Document(d.id(), d.title(), d.content(), d.contentHash())).toList());
        String version = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(JSON.writeValueAsBytes(worksheet)));
        Files.createDirectories(outputDir);
        var writer = JSON.writerWithDefaultPrettyPrinter();
        var rankings = new LinkedHashMap<String, Map<String, List<String>>>();
        rankings.put("hybrid", original);
        rankings.put("bm25", bmRanks);
        rankings.put("expanded", ranks);
        if (!blind) writer.writeValue(outputDir.resolve("rankings-" + version + ".json").toFile(), rankings);
        writer.writeValue(outputDir.resolve("worksheet.json").toFile(), worksheet);
        var blank = new Sheet(version, "", "", prompts.stream().map(p -> new Label(p.question().id(), null, "")).toList());
        writer.writeValue(outputDir.resolve("blank.json").toFile(), blank);
        String template = Files.readString(Path.of("src/test/resources/rag/review.html"));
        String data = JSON.writeValueAsString(Map.of("worksheet", worksheet, "blank", blank));
        Files.writeString(outputDir.resolve("review.html"), template.replace("__DATA__", data.replace("<", "\\u003c")));
        if (directory == null) {
            Files.writeString(outputDir.resolve("resolve.html"), Files.readString(Path.of("src/test/resources/rag/resolve.html"))
                .replace("__DATA__", data.replace("<", "\\u003c")));
        }
        if (blind) {
            System.out.println("Blind worksheet only: " + version);
            return;
        }
        if (directory == null) {
            System.out.printf("RAG dry run: queries=%d approved=%d empty=%d. No labels, no quality metrics.%n",
                ranks.size(), docs.size(), ranks.values().stream().filter(List::isEmpty).count());
            return;
        }
        Path dir = Path.of(directory);
        var a = JSON.readValue(dir.resolve("a.json").toFile(), Sheet.class);
        var b = JSON.readValue(dir.resolve("b.json").toFile(), Sheet.class);
        var file = dir.resolve("resolution.json");
        var resolution = Files.exists(file) ? JSON.readValue(file.toFile(), Sheet.class) : null;
        var report = evaluate(version, prompts, ranks, a, b, resolution);
        writer.writeValue(outputDir.resolve("agreement-" + version + ".json").toFile(), agreement(prompts, a, b));
        var comparison = compare(version, report, rankings);
        var comparisonFile = outputDir.resolve("comparison-" + version + ".json");
        var promptsById = prompts.stream().collect(Collectors.toMap(p -> p.question().id(), p -> p));
        var diagnostics = new Diagnostics(version, report.rows().stream()
            .map(row -> diagnose(row, promptsById.get(row.id()), docs)).toList());
        var output = outputDir.resolve("report-" + version + ".json");
        var details = outputDir.resolve("diagnostics-" + version + ".json");
        writer.writeValue(details.toFile(), diagnostics);
        writer.writeValue(output.toFile(), report);
        writer.writeValue(comparisonFile.toFile(), comparison);
        System.out.println("RAG comparison: " + comparisonFile);
        comparison.summaries().forEach((name, summary) -> System.out.println(name + " " + summary));
        System.out.println("RAG diagnostics: " + details);
        System.out.println("RAG report: " + output + " " + report.macro());
    }

    // Binary decisions on eligible (question, document) pairs, before arbitration.
    record Agreement(int bothYes, int onlyA, int onlyB, int bothNo, double observed, Double kappa) {}
    private static Agreement agreement(List<Prompt> prompts, Sheet a, Sheet b) {
        Map<String,Set<String>> left = new HashMap<>(), right = new HashMap<>();
        a.labels().forEach(l -> left.put(l.id(), Set.copyOf(l.relevant())));
        b.labels().forEach(l -> right.put(l.id(), Set.copyOf(l.relevant())));
        int[] counts = new int[4];
        for (var p : prompts) {
            String id = p.question().id();
            for (String doc : p.eligible()) {
                int vote = (left.get(id).contains(doc) ? 2 : 0) + (right.get(id).contains(doc) ? 1 : 0);
                counts[vote]++;
            }
        }
        double n = Arrays.stream(counts).sum();
        assertTrue(n > 0);
        double observed = (counts[0] + counts[3]) / n;
        double pa = (counts[2] + counts[3]) / n, pb = (counts[1] + counts[3]) / n;
        double chance = pa * pb + (1 - pa) * (1 - pb);
        return new Agreement(counts[3], counts[2], counts[1], counts[0], observed,
            chance == 1 ? null : (observed - chance) / (1 - chance));
    }

    @Test void pairAgreementPrecedesResolutionAndHandlesConstantLabels() {
        var pool = List.of(new Prompt(new Question("1","question"), KnowledgeBase.Filters.none(), List.of("a","b","c","d")));
        var a = fixture("a",new Label("1",List.of("a","b"),""));
        var b = fixture("b",new Label("1",List.of("a","c"),""));
        assertEquals(new Agreement(1,1,1,1,0.5,0.0), agreement(pool,a,b));
        var empty = fixture("none",new Label("1",List.of(),""));
        assertNull(agreement(pool,empty,empty).kappa());
    }

    private static List<String> topBm25(Map<String, Double> scores) {
        return scores.keySet().stream().filter(id -> scores.get(id) > 0)
            .sorted(Comparator.comparingDouble((String id) -> scores.get(id)).reversed().thenComparing(id -> id))
            .limit(3).toList();
    }

    private static Comparison compare(String version, Report reference, Map<String, Map<String, List<String>>> ranks) {
        Map<String, Summary> summaries = new LinkedHashMap<>();
        Map<String, Map<String, Ranking>> rows = new LinkedHashMap<>();
        for (var run : ranks.entrySet()) {
            List<Row> scored = new ArrayList<>();
            for (Row row : reference.rows()) {
                List<String> ids = Objects.requireNonNull(run.getValue().get(row.id()));
                assertTrue(ids.size() <= 3 && new HashSet<>(ids).size() == ids.size());
                Metrics metrics = row.relevant().isEmpty() ? null : score(ids, row.relevant());
                scored.add(new Row(row.id(), ids, row.relevant(), metrics));
                rows.computeIfAbsent(row.id(), key -> new LinkedHashMap<>()).put(run.getKey(), new Ranking(ids, metrics));
            }
            var result = summarize(scored, reference.disagreements());
            int hits = (int) scored.stream().filter(r -> r.scores() != null && r.scores().mrr3() > 0).count();
            summaries.put(run.getKey(), new Summary(hits, (double) hits / result.scored(), result.emptyResults(), result.macro()));
        }
        return new Comparison(version, reference.total(), reference.scored(), summaries, rows);
    }

    // Inspect only the approved, eligible pool. Labels never influence search or ranking.
    private static Diagnosis diagnose(Row row, Prompt prompt, List<KnowledgeBase.Document> docs) {
        var eligible = Set.copyOf(prompt.eligible());
        var pool = docs.stream().filter(d -> eligible.contains(d.id())).toList();
        var scores = KnowledgeBase.bm25(StudyQuery.expand(GardenChatController.sanitize(prompt.question().query())), pool);
        var lexical = scores.entrySet().stream().filter(e -> e.getValue() > 0)
            .map(Map.Entry::getKey).collect(Collectors.toSet());
        return classify(row, lexical);
    }

    private static Diagnosis classify(Row row, Set<String> lexical) {
        assertTrue(lexical.containsAll(row.retrieved()), "Check the lexical gate for " + row.id());
        int matches = (int) row.relevant().stream().filter(lexical::contains).count();
        int hits = (int) row.retrieved().stream().filter(row.relevant()::contains).count();
        Outcome outcome = row.relevant().isEmpty() ? Outcome.NO_REFERENCE
            : hits > 0 ? Outcome.HIT
            : matches == 0 ? Outcome.NO_LEXICAL_OVERLAP : Outcome.OUTSIDE_TOP_THREE;
        return new Diagnosis(row.id(), outcome, row.relevant().size(), matches, hits);
    }

    private static Map<String, Label> validate(Sheet sheet, String version, Map<String, List<String>> eligible) {
        assertEquals(version, sheet.version(), "Worksheet changed. Review labels again.");
        assertFalse(sheet.reviewer().isBlank(), "Missing reviewer");
        assertFalse(LocalDate.parse(sheet.date()).isAfter(LocalDate.now()), "Future review date");
        Map<String, Label> byId = new HashMap<>();
        for (Label label : sheet.labels()) {
            String id = label.id();
            assertTrue(eligible.containsKey(id), "Unexpected question: " + id);
            assertNull(byId.put(id, label), "Repeated question: " + id);
            assertNotNull(label.relevant(), "Unreviewed question: " + id);
            assertEquals(label.relevant().size(), new HashSet<>(label.relevant()).size(), "Repeated document: " + id);
            assertTrue(eligible.get(id).containsAll(label.relevant()), "Ineligible document: " + id);
        }
        assertEquals(eligible.keySet(), byId.keySet(), "Incomplete review");
        return byId;
    }

    private static Report evaluate(String version, List<Prompt> prompts, Map<String, List<String>> ranks,
                                   Sheet first, Sheet second, Sheet resolution) {
        assertFalse(first.reviewer().strip().equalsIgnoreCase(second.reviewer().strip()), "Two reviewers required");
        Map<String, List<String>> eligible = new LinkedHashMap<>();
        prompts.forEach(p -> eligible.put(p.question().id(), p.eligible()));
        var a = validate(first, version, eligible);
        var b = validate(second, version, eligible);
        Map<String, List<String>> conflicts = new LinkedHashMap<>();
        eligible.forEach((id, ids) -> {
            if (!Set.copyOf(a.get(id).relevant()).equals(Set.copyOf(b.get(id).relevant()))) conflicts.put(id, ids);
        });
        if (!conflicts.isEmpty()) assertNotNull(resolution, "Resolve disagreements: " + conflicts.keySet());
        Map<String, Label> decisions = resolution == null ? Map.of() : validate(resolution, version, conflicts);
        List<Row> rows = new ArrayList<>();
        for (String id : eligible.keySet()) {
            Label label = decisions.getOrDefault(id, a.get(id));
            if (decisions.containsKey(id)) assertFalse(label.reason().isBlank(), "Missing resolution reason: " + id);
            Set<String> gold = new TreeSet<>(label.relevant());
            var retrieved = ranks.get(id);
            rows.add(new Row(id, retrieved, gold, gold.isEmpty() ? null : score(retrieved, gold)));
        }
        return summarize(rows, conflicts.size());
    }

    private static Report summarize(List<Row> rows, int disagreements) {
        List<Metrics> valid = rows.stream().map(Row::scores).filter(Objects::nonNull).toList();
        assertFalse(valid.isEmpty(), "No questions with relevant documents");
        var macro = new Metrics(valid.stream().mapToDouble(Metrics::recall1).average().orElseThrow(),
            valid.stream().mapToDouble(Metrics::recall3).average().orElseThrow(),
            valid.stream().mapToDouble(Metrics::mrr3).average().orElseThrow(),
            valid.stream().mapToDouble(Metrics::ndcg3).average().orElseThrow());
        return new Report(rows.size(), valid.size(), rows.stream().mapToInt(r -> r.relevant().size()).sum(),
            (int) rows.stream().filter(r -> r.retrieved().isEmpty()).count(), disagreements, macro, rows);
    }

    private static Metrics score(List<String> retrieved, Set<String> relevant) {
        double hits = 0, reciprocal = 0, dcg = 0, ideal = 0;
        for (int i = 0; i < 3; i++) {
            double weight = Math.log(2) / Math.log(i + 2);
            if (i < relevant.size()) ideal += weight;
            if (i < retrieved.size() && relevant.contains(retrieved.get(i))) {
                hits++;
                if (reciprocal == 0) reciprocal = 1.0 / (i + 1);
                dcg += weight;
            }
        }
        double first = reciprocal == 1 ? 1.0 / relevant.size() : 0;
        return new Metrics(first, hits / relevant.size(), reciprocal, dcg / ideal);
    }

    @Test void diagnosticsSeparateUnscoredQuestionsFromLexicalAndRankingMisses() {
        var lexical = Set.of("a", "b", "c", "d");
        var top = List.of("a", "b", "c");
        assertEquals(Outcome.NO_REFERENCE, classify(new Row("1", top, Set.of(), null), lexical).outcome());
        assertEquals(new Diagnosis("2", Outcome.HIT, 3, 2, 1),
            classify(new Row("2", top, Set.of("b", "d", "e"), null), lexical));
        assertEquals(Outcome.NO_LEXICAL_OVERLAP, classify(new Row("3", top, Set.of("e"), null), lexical).outcome());
        assertEquals(Outcome.OUTSIDE_TOP_THREE, classify(new Row("4", top, Set.of("d"), null), lexical).outcome());
        assertThrows(AssertionError.class, () -> classify(new Row("5", top, Set.of("a"), null), Set.of("a")));
    }

    @Test void lexicalBaselineDropsZeroesAndBreaksTiesById() {
        assertEquals(List.of("b","a","c"), topBm25(Map.of("c",1.0,"b",2.0,"a",1.0,"d",1.0,"e",0.0)));
        assertTrue(topBm25(Map.of("x",0.0)).isEmpty());
    }

    @Test void checkNewPhrasingsSeparatelyFromDevelopmentQuestions() throws Exception {
        var kb = new KnowledgeBase(new DefaultListableBeanFactory().getBeanProvider(JdbcTemplate.class), JSON);
        var rows = new ArrayList<ProbeResult>();
        Set<String> seen = new HashSet<>();
        for (String line : Files.readAllLines(Path.of("src/test/resources/rag/questions.jsonl"))) {
            seen.add(JSON.readValue(line, Question.class).query());
        }
        for (String line : Files.readAllLines(Path.of("src/test/resources/rag/paraphrases.jsonl"))) {
            var p = JSON.readValue(line, Paraphrase.class);
            assertTrue(seen.add(p.query()));
            assertFalse(p.topics().isEmpty());
            for (String prefix : p.topics()) {
                assertFalse(prefix.isBlank());
                assertTrue(kb.catalog().stream().anyMatch(doc -> doc.id().startsWith(prefix)));
            }
            var filters = KnowledgeBase.userFilters(HISTORY, p.query());
            var allowed = StudyAgentPolicy.searchCandidates(p.query(), HISTORY, List.of(), 3).stream()
                .map(ActivityCatalog.Activity::id).collect(Collectors.toSet());
            var query = GardenChatController.sanitize(p.query());
            var original = kb.searchLiteral(query, allowed, filters).citations().stream().map(KnowledgeBase.Citation::id).toList();
            var candidate = kb.search(query, allowed, filters).citations().stream().map(KnowledgeBase.Citation::id).toList();
            rows.add(new ProbeResult(query, original, candidate, p.hit(original), p.hit(candidate)));
        }
        assertEquals(12, rows.size());
        Files.createDirectories(OUTPUT);
        JSON.writerWithDefaultPrettyPrinter().writeValue(OUTPUT.resolve("paraphrases.json").toFile(), rows);
        assertTrue(rows.stream().noneMatch(r -> r.before() && !r.after()), "Lost a previously covered topic");
        assertTrue(rows.stream().anyMatch(r -> !r.before() && r.after()), "No topic coverage gain");
        System.out.printf("Probe topics: before=%d after=%d total=%d%n", rows.stream().filter(ProbeResult::before).count(),
            rows.stream().filter(ProbeResult::after).count(), rows.size());
    }

    @Test void scoresUseAllRelevantDocumentsAndStopAtThree() {
        var result = score(List.of("x", "a", "b", "c"), Set.of("a", "b", "c", "d"));
        assertEquals(0, result.recall1());
        assertEquals(0.5, result.recall3());
        assertEquals(0.5, result.mrr3());
        assertEquals((0.6309297536 + 0.5) / (1 + 0.6309297536 + 0.5), result.ndcg3(), 1e-9);
        assertEquals(new Metrics(0, 0, 0, 0), score(List.of(), Set.of("d")));
        assertEquals(new Metrics(0.5, 1, 1, 1), score(List.of("a", "b"), Set.of("a", "b")));
    }

    @Test void independentReviewsRequireCompleteConsistentLabelsAndReasonedDecisions() {
        var prompts = List.of(new Prompt(new Question("1", "one"), KnowledgeBase.Filters.none(), List.of("x", "y")),
            new Prompt(new Question("2", "two"), KnowledgeBase.Filters.none(), List.of("x")),
            new Prompt(new Question("3", "three"), KnowledgeBase.Filters.none(), List.of("x")));
        Map<String, List<String>> ranks = Map.of("1", List.of("x"), "2", List.of(), "3", List.of("x"));
        var x = new Label("1", List.of("x"), "");
        var y = new Label("1", List.of("y"), "");
        var miss = new Label("2", List.of("x"), "");
        var none = new Label("3", List.of(), "");
        var a = fixture("A", x, miss, none);
        var b = fixture("B", y, miss, none);
        assertThrows(AssertionError.class, () -> evaluate("v", prompts, ranks, a, a, null));
        assertThrows(AssertionError.class, () -> evaluate("v", prompts, ranks, a, b, null));
        assertThrows(AssertionError.class, () -> evaluate("v", prompts, ranks, a, b, fixture("A", x)));
        assertThrows(AssertionError.class, () -> evaluate("changed", prompts, ranks, a, b, null));
        assertThrows(AssertionError.class, () -> evaluate("v", prompts, ranks, a, fixture("B", x, miss), null));
        for (Label invalid : List.of(new Label("1", null, ""), new Label("1", List.of("z"), ""),
                new Label("1", List.of("x", "x"), ""), miss)) {
            assertThrows(AssertionError.class, () -> evaluate("v", prompts, ranks, a, fixture("B", invalid, miss, none), null));
        }
        var report = evaluate("v", prompts, ranks, a, b, fixture("A", new Label("1", List.of("x"), "fixture")));
        assertEquals(3, report.total());
        assertEquals(2, report.scored());
        assertEquals(2, report.relevantPairs());
        assertEquals(1, report.disagreements());
        assertEquals(1, report.emptyResults());
        assertEquals(new Metrics(.5, .5, .5, .5), report.macro());
        var comparison = compare("v", report, Map.of("original", ranks,
            "alternate", Map.of("1", List.of("y","x"), "2", List.of("x"), "3", List.of())));
        assertEquals(.5, comparison.summaries().get("original").hit3());
        assertEquals(1.0, comparison.summaries().get("alternate").hit3());
        assertEquals(.75, comparison.summaries().get("alternate").macro().mrr3());
        assertNull(comparison.rows().get("3").get("alternate").metrics());
    }

    private static Sheet fixture(String reviewer, Label... labels) {
        return new Sheet("v", reviewer, "2025-01-01", List.of(labels));
    }
}
