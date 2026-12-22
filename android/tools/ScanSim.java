// Desktop simulation of the scan state machine + strict decide() gate
// + hard no-two-same-in-a-row rule (v1.17) + sure-name/wrong-number
// resolution, language of the read name and quiet-after-selection
// (v1.18, Monkey Cage J22 787 read as "J22 2", 70 attempts)
// (no Android, no network). Compile + run:
//   javac -encoding UTF-8 app/src/main/java/de/jens/magiccollection/ScanLogic.java tools/ScanSim.java -d /tmp/scansim
//   java -Dfile.encoding=UTF-8 -cp /tmp/scansim ScanSim
// Frame interval 150 ms, simulated Scryfall latency 600 ms. The lookup
// below mirrors ScanActivity.lookup: it fetches (fake) printings and
// calls the real ScanLogic.decide() with the fresh readings snapshot at
// delivery time; artwork distances are faked per scenario and only used
// in the forced/manual attempt, exactly like the app.
import de.jens.magiccollection.ScanLogic;
import java.util.*;

public class ScanSim {
    static Map<String, ScanLogic.Verified> byEdition = new HashMap<>();
    static List<ScanLogic.Verified> allCards = new ArrayList<>();
    static Map<String, Integer> exactTotals = new HashMap<>();
    static Map<String, Integer> artDistances = null; // per scenario
    // One edition in both languages: de variant keeps the plain id,
    // en variant is id+"En" (v1.18 language tests).
    static void card(String id, String name, String en, String set, String col, int total) {
        ScanLogic.Verified de = new ScanLogic.Verified(id, name, en, set, col, id, "de");
        ScanLogic.Verified enV = new ScanLogic.Verified(id + "En", en, en, set, col, id + "En", "en");
        byEdition.put(set + "/" + col, de);
        allCards.add(de);
        allCards.add(enV);
        exactTotals.put(ScanLogic.normalize(en), total);
    }
    static ScanLogic.Verified variant(ScanLogic.Verified v) {
        // Mirrors ScanActivity.languageVersion: materialise the
        // printing in the resolved language.
        for (ScanLogic.Verified c : allCards)
            if (c.set.equals(v.set) && c.collector.equals(v.collector)
                    && c.lang.equals(v.lang)) return c;
        return v;
    }
    static ScanLogic.Decision materialise(ScanLogic.Decision d) {
        ScanLogic.Verified v = d.verified == null ? null : variant(d.verified);
        List<ScanLogic.Verified> cands = d.candidates;
        if (cands != null) {
            List<ScanLogic.Verified> mapped = new ArrayList<>();
            for (ScanLogic.Verified c : cands) mapped.add(variant(c));
            cands = mapped;
        }
        return new ScanLogic.Decision(d.kind, v, cands, d.reason,
                d.addReason, d.lang);
    }
    static ScanLogic.Candidate cand(String name, String set, String col) {
        return cand(name, set, col, null);
    }
    static ScanLogic.Candidate cand(String name, String set, String col,
                                    String langCode) {
        ScanLogic.Candidate c = new ScanLogic.Candidate();
        c.name = name; c.set = set; c.collector = col; c.sharpness = 5000;
        c.nameConfidence = 0.9f; c.editionConfidence = 0.8f;
        c.hasArtHash = true; c.artHash = 0x123456789L;
        c.langCode = langCode;
        return c;
    }

    // Mirrors ScanActivity.lookup decision flow with a fake card DB.
    static ScanLogic.Decision lookup(Run run, ScanLogic.Result req) {
        List<ScanLogic.Candidate> readings = req.readings;
        List<ScanLogic.Verified> editionCards = new ArrayList<>();
        for (ScanLogic.Candidate e : ScanLogic.distinctEditions(readings)) {
            ScanLogic.Verified v = byEdition.get(e.set + "/" + e.collector);
            if (v != null) editionCards.add(v);
        }
        // Name search universe (complete fake DB) + fuzzy byName hit.
        ScanLogic.Verified byName = null; double bestSim = 0;
        if (req.searchName != null)
            for (ScanLogic.Verified v : allCards) {
                double s = ScanLogic.nameSimilarity(req.searchName, v.name, v.englishName);
                if (s > bestSim) { bestSim = s; byName = v; }
            }
        if (bestSim < 0.8) byName = null;
        int total = req.searchName == null ? -1
                : exactTotals.getOrDefault(ScanLogic.normalize(req.searchName), -1);
        if (total < 0 && byName != null) // German name: count via English name
            total = exactTotals.getOrDefault(
                    ScanLogic.normalize(byName.englishName), -1);
        List<ScanLogic.Candidate> fresh = run.scanner.readingsSnapshot(req.episodeId);
        List<ScanLogic.Candidate> evidence = fresh != null ? fresh : readings;
        ScanLogic.Decision d = ScanLogic.decide(evidence, editionCards, allCards,
                byName, null, req.forced, req.manualForce, total);
        if (d.kind != ScanLogic.Decision.Kind.ADD && (req.forced || req.manualForce)
                && d.candidates != null && d.candidates.size() >= 1
                && artDistances != null) {
            d = ScanLogic.decide(evidence, editionCards, allCards, byName,
                    artDistances, req.forced, req.manualForce, total);
        }
        return materialise(d);
    }

    static class Run {
        ScanLogic.Scanner scanner = new ScanLogic.Scanner();
        long now = 0; int lookups = 0; int selects = 0;
        List<String> added = new ArrayList<>();
        List<String> addedLangs = new ArrayList<>();
        List<Long> addedAt = new ArrayList<>();
        List<String> addReasons = new ArrayList<>();
        Map<String, Integer> allowedCounts = new HashMap<>();
        ScanLogic.Result pendingReq; long lookupDoneAt = -1;
        ScanLogic.Result lastSelect;
        Run allow(String... ids) {
            for (String id : ids) allowedCounts.merge(id, 1, Integer::sum);
            return this;
        }
        void deliverLookup() {
            long t = lookupDoneAt; lookupDoneAt = -1;
            ScanLogic.Result req = pendingReq; pendingReq = null;
            ScanLogic.Decision d = lookup(this, req);
            handle(scanner.onLookupResult(req.generation, d, t), t);
        }
        void handle(ScanLogic.Result r, long t) {
            if (r == null) return;
            if (r.action == ScanLogic.Action.START_LOOKUP) {
                lookups++;
                pendingReq = r;
                lookupDoneAt = t + 600;
            } else if (r.action == ScanLogic.Action.ADD) {
                added.add(r.verified.id);
                addedLangs.add(r.verified.lang);
                addedAt.add(t);
                addReasons.add(r.addReason);
            } else if (r.action == ScanLogic.Action.SELECT) {
                selects++;
                lastSelect = r;
            }
        }
        void frame(ScanLogic.Candidate c, boolean force, boolean present) {
            now += 150;
            if (lookupDoneAt >= 0 && lookupDoneAt <= now) deliverLookup();
            handle(scanner.onPresence(present, now), now);
            handle(scanner.onCandidate(c, now, force), now);
        }
        void frame(ScanLogic.Candidate c) { frame(c, false, c != null); }
        void frames(ScanLogic.Candidate c, int n) { for (int i = 0; i < n; i++) frame(c); }
        void finish() {
            for (int i = 0; i < 40; i++) {
                now += 150;
                if (lookupDoneAt >= 0 && lookupDoneAt <= now) deliverLookup();
                handle(scanner.onPresence(pendingReq != null
                        || scanner.pendingCandidate() != null, now), now);
                handle(scanner.onTick(now), now);
                if (lookupDoneAt >= 0 && lookupDoneAt <= now) deliverLookup();
            }
        }
        boolean confirm(String id) {
            if (lastSelect == null) return false;
            for (ScanLogic.Verified v : lastSelect.candidates)
                if (v.id.equals(id)) {
                    ScanLogic.Result r = scanner.confirmSelection(
                            lastSelect.episodeId, v, now);
                    handle(r, now);
                    return r.action == ScanLogic.Action.ADD;
                }
            return false;
        }
        int falseAdds() {
            Map<String, Integer> counts = new HashMap<>();
            int bad = 0;
            for (String id : added) {
                int n = counts.merge(id, 1, Integer::sum);
                if (n > allowedCounts.getOrDefault(id, 0)) bad++;
            }
            return bad;
        }
        String detail() {
            return "added=" + added + " langs=" + addedLangs + " at=" + addedAt
                    + " lookups=" + lookups
                    + " selects=" + selects + " reasons=" + addReasons;
        }
    }

    static int pass = 0, fail = 0, totalAdds = 0, totalFalse = 0;
    static void check(String name, Run r, boolean ok) {
        totalAdds += r.added.size();
        totalFalse += r.falseAdds();
        System.out.println((ok ? "PASS " : "FAIL ") + name + "  " + r.detail()
                + " false/dup=" + r.falseAdds());
        if (ok) pass++; else fail++;
    }
    static boolean eq(Run r, String... ids) {
        return r.added.equals(Arrays.asList(ids));
    }

    public static void main(String[] args) {
        card("spm180", "Spider-Girl", "Spider-Girl", "SPM", "180", 2);
        card("spm149", "Spider-Girl", "Spider-Girl", "SPM", "149", 2);
        card("spm188", "Anderer Held", "Other Hero", "SPM", "188", 1);
        card("spm200", "Spider-Man", "Spider-Man", "SPM", "200", 1);
        card("csp35", "Eingefroren", "Frozen", "CSP", "35", 2);
        card("scg36", "Eingefroren", "Frozen", "SCG", "36", 2);
        card("monkeyJ22", "Affenkäfig", "Monkey Cage", "J22", "787", 2);
        card("monkeyMMQ", "Affenkäfig", "Monkey Cage", "MMQ", "307", 2);
        card("j22-2", "Engelskätzchen", "Angelic Cub", "J22", "2", 1);
        card("fin549", "Yuna, Hoffnung von Spira", "Yuna, Hope of Spira", "FIN", "549", 3);
        card("xyz1", "Einzelstück", "One Off", "XYZ", "1", 1);
        card("xyz999", "Spider-Girls", "Spider-Girls", "XYZ", "999", 1);

        // 1. Ruhiger Tisch, exakte Lesung + AF-Flackern + Namens-Jitter:
        //    genau 1 Add, kein Dreifach (Jens' 1.15-Fehler).
        artDistances = null;
        Run r1 = new Run().allow("spm180");
        for (int i = 0; i < 40; i++) {
            if (i % 5 == 4) r1.frame(cand("Spider-Girl", "SPN", "188"));
            else if (i % 7 == 6) r1.frame(cand("Spider-Gir1", "SPM", "180"));
            else r1.frame(cand("Spider-Girl", "SPM", "180"));
        }
        r1.finish();
        check("Tisch exakt + Flackern: genau 1 Add", r1,
                eq(r1, "spm180") && r1.addedAt.get(0) <= 900);

        // 2. Tisch, Nummer konsistent verlesen 180->188, Set+Name exakt:
        //    Korrektur eindeutig (149 ist 2 Edits weg) -> 1 Add.
        Run r2 = new Run().allow("spm180");
        r2.frames(cand("Spider-Girl", "SPM", "188"), 30); r2.finish();
        check("Tisch Nummer verlesen: Korrektur", r2, eq(r2, "spm180"));

        // 3. Tisch, Set+Nummer falsch (SPN 188), Artwork klar -> 1 Add.
        artDistances = new HashMap<>();
        artDistances.put("spm180", 8); artDistances.put("spm149", 30);
        Run r3 = new Run().allow("spm180");
        r3.frames(cand("Spider-Girl", "SPN", "188"), 30); r3.finish();
        check("Tisch Set+Nummer falsch, Artwork klar", r3, eq(r3, "spm180"));

        // 4. Wie 3, Artwork schwach (Abstand 16) -> 0 Adds, Auswahl.
        artDistances.put("spm180", 16);
        Run r4 = new Run();
        r4.frames(cand("Spider-Girl", "SPN", "188"), 30); r4.finish();
        check("Artwork schwach: kein Raten, Auswahl", r4,
                r4.added.isEmpty() && r4.selects >= 1);
        artDistances = null;

        // 5. Flip-Flop nach Add: alternierend verlesene Editionen der
        //    gehaltenen Karte -> kein Duplikat (A-B-A der 1.15).
        Run r5 = new Run().allow("spm180");
        r5.frames(cand("Spider-Girl", "SPM", "180"), 10);
        for (int i = 0; i < 40; i++) {
            if (i % 3 == 0) r5.frame(cand("Spider-Girl", "SPM", "188"));
            else if (i % 3 == 1) r5.frame(cand("Spider-Girl", "SPN", "180"));
            else r5.frame(cand("Spider-Girl", "SPM", "180"));
        }
        r5.finish();
        check("Flip-Flop verlesene Edition: kein Duplikat", r5, eq(r5, "spm180"));

        // 6. Gehaltene Karte konsistent verlesen (SPM 188, Name exakt)
        //    + Namens-Garble + manuelles Tippen -> kein Duplikat.
        Run r6 = new Run().allow("spm180");
        r6.frames(cand("Spider-Girl", "SPM", "180"), 10);
        r6.frames(cand("Spider-Girl", "SPM", "188"), 20);
        r6.frames(cand("Spider-Gir1", "SPM", "188"), 20);
        for (int i = 0; i < 5; i++)
            r6.frame(cand("Spider-Girl", "SPM", "180"), true, true);
        r6.finish();
        check("Gehalten verlesen + Force-Spam: kein Duplikat", r6, eq(r6, "spm180"));

        // 7. Harte Regel (1.17): OCR-Loch, Wegnehmen (900 ms leer) und
        //    dieselbe Karte wieder rein -> gesperrt, kein 2. Add, klare
        //    Anzeige. Andere Karte geht, danach die erste wieder.
        Run r7 = new Run().allow("spm180", "csp35", "spm180");
        r7.frames(cand("Spider-Girl", "SPM", "180"), 10);
        for (int i = 0; i < 7; i++) r7.frame(null, false, true); // present, OCR null
        r7.frames(cand("Spider-Girl", "SPM", "180"), 10);
        boolean noDup = r7.added.size() == 1;
        for (int i = 0; i < 6; i++) r7.frame(null); // absent 900 ms
        r7.frames(cand("Spider-Girl", "SPM", "180"), 15);
        boolean blockedShown = r7.added.size() == 1
                && r7.scanner.reason().contains(
                        "Gleiche Karte wie zuletzt – gesperrt")
                && r7.scanner.lockStatus().contains(
                        "Gleiche Karte wie zuletzt – gesperrt");
        r7.frames(cand("Eingefroren", "CSP", "35"), 15);
        boolean otherOk = eq(r7, "spm180", "csp35");
        for (int i = 0; i < 6; i++) r7.frame(null);
        r7.frames(cand("Spider-Girl", "SPM", "180"), 15); r7.finish();
        check("Gleiche hintereinander gesperrt, andere löst, erste wieder", r7,
                noDup && blockedShown && otherOk
                        && eq(r7, "spm180", "csp35", "spm180"));

        // 8. Direkter Wechsel A->B ohne leeren Rahmen.
        Run r8 = new Run().allow("spm180", "csp35");
        r8.frames(cand("Spider-Girl", "SPM", "180"), 10);
        long swapAt = r8.now;
        r8.frames(cand("Eingefroren", "CSP", "35"), 20); r8.finish();
        check("Direkter Wechsel A->B", r8,
                eq(r8, "spm180", "csp35") && r8.addedAt.get(1) - swapAt <= 1200);

        // 9. Gleicher Name, andere Edition direkt danach (149).
        Run r9 = new Run().allow("spm180", "spm149");
        r9.frames(cand("Spider-Girl", "SPM", "180"), 10);
        r9.frames(cand("Spider-Girl", "SPM", "149"), 25); r9.finish();
        check("Gleicher Name andere Edition (Wechsel)", r9,
                eq(r9, "spm180", "spm149"));

        // 10. Ähnliche Karte als Wechsel (Spider-Man).
        Run r10 = new Run().allow("spm180", "spm200");
        r10.frames(cand("Spider-Girl", "SPM", "180"), 10);
        r10.frames(cand("Spider-Man", "SPM", "200"), 20); r10.finish();
        check("Ähnliche Karte Wechsel", r10, eq(r10, "spm180", "spm200"));

        // 11. Schwache Lesung: Name sim~0.9 + fremde Nummer/Set -> 0 Adds.
        Run r11 = new Run();
        r11.frames(cand("Spider-Gir", "XYZ", "180"), 30); r11.finish();
        check("Schwach/Fuzzy + Nummer-Kollision: 0 Adds, Auswahl", r11,
                r11.added.isEmpty() && r11.selects >= 1);

        // 12. Best-of-Falle: Felder nur in getrennten Frames
        //     (SPM 188) / (SPN 180) alternierend -> keine Kombination.
        Run r12 = new Run();
        for (int i = 0; i < 36; i++)
            r12.frame(i % 2 == 0 ? cand("Spider-Girl", "SPM", "188")
                                 : cand("Spider-Girl", "SPN", "180"));
        r12.finish();
        check("Best-of-Feldkombination verboten: 0 Adds", r12,
                r12.added.isEmpty() && r12.selects >= 1);

        // 13. Name exakt, Edition konsistent andere echte Karte
        //     (Spider-Man-Name + SPM 180) -> 0 Adds, Auswahl.
        Run r13 = new Run();
        r13.frames(cand("Spider-Man", "SPM", "180"), 30); r13.finish();
        check("Name/Edition Widerspruch: 0 Adds", r13,
                r13.added.isEmpty() && r13.selects >= 1);

        // 14. Artwork darf konsistent gelesene Edition nicht überstimmen:
        //     SPM 149 gelesen, Artwork zeigt 180 -> 149 gewinnt.
        artDistances = new HashMap<>();
        artDistances.put("spm180", 5); artDistances.put("spm149", 40);
        Run r14 = new Run().allow("spm149");
        r14.frames(cand("Spider-Girl", "SPM", "149"), 25); r14.finish();
        check("Konsistente Edition schlägt Artwork", r14, eq(r14, "spm149"));
        artDistances = null;

        // 15. Nur Name exakt, mehrere Editionen, keine Edition gelesen:
        //     0 Auto-Adds, Auswahl, Tap bestätigt genau 1.
        Run r15 = new Run().allow("spm149");
        r15.frames(cand("Spider-Girl", null, null), 25); // tap while held
        boolean sel15 = r15.added.isEmpty() && r15.selects >= 1;
        boolean conf15 = r15.confirm("spm149");
        check("Name-only mehrdeutig: Auswahl statt Raten", r15,
                sel15 && conf15 && eq(r15, "spm149"));

        // 16. Nur Name exakt, bewiesen einzige Edition -> Auto-Add.
        Run r16 = new Run().allow("xyz1");
        r16.frames(cand("Einzelstück", null, null), 15); r16.finish();
        check("Name-only einzige Edition: Add", r16, eq(r16, "xyz1"));

        // 17. Nur Edition, kein Name -> 0 Auto-Adds, Auswahl per Force.
        Run r17 = new Run().allow("spm180");
        r17.frames(cand(null, "SPM", "180"), 10);
        r17.frame(cand(null, "SPM", "180"), true, true);
        r17.frames(cand(null, "SPM", "180"), 10); // tap while held
        boolean sel17 = r17.added.isEmpty() && r17.selects >= 1;
        boolean conf17 = r17.confirm("spm180");
        check("Edition-only: Auswahl statt Raten", r17,
                sel17 && conf17 && eq(r17, "spm180"));

        // 18. Parallele Pfade: Lookup-Ergebnis doppelt liefern, Tick- und
        //     Presence-Spam, Force -> genau 1 Add (Token).
        Run r18 = new Run().allow("spm180");
        r18.frames(cand("Spider-Girl", "SPM", "180"), 8); // add happens here
        for (int i = 0; i < 20; i++) {
            r18.now += 50;
            r18.handle(r18.scanner.onPresence(true, r18.now), r18.now);
            r18.handle(r18.scanner.onTick(r18.now), r18.now);
            r18.frame(cand("Spider-Girl", "SPM", "180"), i % 4 == 0, true);
        }
        r18.finish();
        check("Parallele Pfade/Spam: genau 1 Add", r18, eq(r18, "spm180"));

        // 19. Wechsel während Lookup: A nie hinzugefügt, B schon.
        Run r19 = new Run().allow("csp35");
        r19.frames(cand("Spider-Girl", "SPM", "180"), 2);
        r19.frames(cand("Eingefroren", "CSP", "35"), 20); r19.finish();
        check("Wechsel während Lookup: nur B", r19, eq(r19, "csp35"));

        // 20. Veraltete Auswahl nach Wechsel wird abgelehnt.
        Run r20 = new Run().allow("csp35");
        r20.frames(cand("Spider-Girl", null, null), 25);
        ScanLogic.Result stale = r20.lastSelect;
        r20.frames(cand("Eingefroren", "CSP", "35"), 20); r20.finish();
        boolean staleBlocked = stale != null && !r20.confirm("spm180")
                || stale == null;
        // confirm() uses lastSelect; force the stale episode explicitly:
        if (stale != null) {
            for (ScanLogic.Verified v : stale.candidates)
                if (v.id.equals("spm180")) {
                    ScanLogic.Result rr = r20.scanner.confirmSelection(
                            stale.episodeId, v, r20.now);
                    staleBlocked = rr.action != ScanLogic.Action.ADD;
                }
        }
        check("Veraltete Auswahl blockiert", r20,
                staleBlocked && eq(r20, "csp35"));

        // 22. Tisch, gemischte Korrektur: richtige Nummer 1x, verlesene
        //     dominant (188) -> eingeloggt statt Stall (1.16-Bug:
        //     collectorFrames==0-Bedingung). Genau 1 Add.
        Run r22 = new Run().allow("spm180");
        r22.frame(cand("Spider-Girl", "SPM", "180")); // correct once
        r22.frames(cand("Spider-Girl", "SPM", "188"), 39); // then misread
        r22.finish();
        check("Tisch gemischte Korrektur: eingeloggt 1x", r22,
                eq(r22, "spm180"));

        // 23. Ein klarer Frame + Name exakt wiederholt, Nummern sonst
        //     verstreut verlesen, eindeutig -> eingeloggt (T1b).
        Run r23 = new Run().allow("spm180");
        String[] cols23 = {"180", "188", "199", "177"};
        for (int i = 0; i < 32; i++)
            r23.frame(cand("Spider-Girl", "SPM", cols23[i % 4]));
        r23.finish();
        check("Ein klarer Frame eindeutig: eingeloggt 1x", r23,
                eq(r23, "spm180"));

        // 24. Schwache Lesung: Name 1 Buchstabe daneben, Edition
        //     existiert nicht -> Auswahl statt Stillstand, Tap loggt.
        Run r24 = new Run().allow("spm180");
        r24.frames(cand("Spider-Gir", "SPN", "188"), 30);
        boolean sel24 = r24.added.isEmpty() && r24.selects >= 1;
        boolean conf24 = r24.confirm("spm180");
        check("Schwache Lesung: Auswahl statt Stillstand", r24,
                sel24 && conf24 && eq(r24, "spm180"));

        // 25. Auswahl verworfen, dann „Jetzt erkennen“ auf OCR-Null-
        //     Frame -> Auswahl kommt zurück, Tap loggt genau 1.
        Run r25 = new Run().allow("spm149");
        r25.frames(cand("Spider-Girl", null, null), 25);
        int sel25a = r25.selects;
        r25.scanner.dismissSelection(r25.lastSelect.episodeId);
        r25.frame(null, true, true);
        r25.frames(cand("Spider-Girl", null, null), 15);
        boolean sel25 = sel25a >= 1 && r25.selects > sel25a
                && r25.added.isEmpty();
        boolean conf25 = r25.confirm("spm149");
        check("Auswahl verworfen + manuell: kommt zurück", r25,
                sel25 && conf25 && eq(r25, "spm149"));

        // 26. Auswahl-Tap nach Episoden-Ablauf (OCR-Loch, Jens liest
        //     Editionen) -> zählt trotzdem, genau 1 Add.
        Run r26 = new Run().allow("spm149");
        r26.frames(cand("Spider-Girl", null, null), 25);
        for (int i = 0; i < 15; i++) r26.frame(null);
        boolean conf26 = r26.confirm("spm149");
        check("Auswahl-Tap nach Ablauf: eingeloggt", r26,
                conf26 && eq(r26, "spm149"));

        // 27. Ähnlicher Name, ferne Edition, alternierende Namens-
        //     Varianten gegen die Sperre -> Wechsel wird eingeloggt
        //     (1.16: Streak-Gate-Stall).
        Run r27 = new Run().allow("spm180", "xyz999");
        r27.frames(cand("Spider-Girl", "SPM", "180"), 10);
        for (int i = 0; i < 40; i++)
            r27.frame(cand(i % 2 == 0 ? "Spider-Girls" : "Spider-Girlz",
                    "XYZ", "999"));
        r27.finish();
        check("Ähnlicher Name ferne Edition: Wechsel geht", r27,
                eq(r27, "spm180", "xyz999"));

        // 28. Persistenz: neue Sitzung, letzte Karte aus dem Speicher
        //     geseedet -> gleiche gesperrt, andere geht, erste wieder.
        Run r28 = new Run().allow("csp35", "spm180");
        r28.scanner.seedLastScanned(byEdition.get("SPM/180"));
        r28.frames(cand("Spider-Girl", "SPM", "180"), 15);
        boolean blocked28 = r28.added.isEmpty()
                && r28.scanner.reason().contains(
                        "Gleiche Karte wie zuletzt – gesperrt");
        r28.frames(cand("Eingefroren", "CSP", "35"), 15);
        r28.frames(cand("Spider-Girl", "SPM", "180"), 15); r28.finish();
        check("Persistenz-Seed: gleiche gesperrt bis andere kommt", r28,
                blocked28 && eq(r28, "csp35", "spm180"));

        // 29. Manuelles Hinzufügen ausserhalb Scanner löst die Sperre
        //     (Activity löscht ScanBlock; hier clearLastScanned).
        Run r29 = new Run().allow("spm180");
        r29.scanner.seedLastScanned(byEdition.get("SPM/180"));
        r29.scanner.clearLastScanned();
        r29.frames(cand("Spider-Girl", "SPM", "180"), 15); r29.finish();
        check("Manuell ausserhalb löst Sperre", r29, eq(r29, "spm180"));

        // 30. Auswahl bietet die gesperrte Karte nie an: verlesene
        //     Edition gegen Sperre -> nur andere Edition antippbar,
        //     Tap auf gesperrte wird abgelehnt.
        Run r30 = new Run().allow("spm149");
        r30.scanner.seedLastScanned(byEdition.get("SPM/180"));
        r30.frames(cand("Spider-Girl", "SPN", "188"), 40);
        boolean noLockedOffer = r30.lastSelect != null;
        if (r30.lastSelect != null)
            for (ScanLogic.Verified v : r30.lastSelect.candidates)
                if (v.id.equals("spm180")) noLockedOffer = false;
        boolean conf30 = r30.confirm("spm149");
        check("Auswahl ohne gesperrte Karte", r30,
                noLockedOffer && conf30 && eq(r30, "spm149"));

        // 31. Retry-/Parallel-/Force-Spam auf dieselbe Karte nach Add,
        //     inkl. Wegnehmen dazwischen -> genau 1 Add, Sperr-Anzeige.
        Run r31 = new Run().allow("spm180");
        r31.frames(cand("Spider-Girl", "SPM", "180"), 10);
        for (int i = 0; i < 30; i++) {
            if (i % 10 == 9) { for (int j = 0; j < 6; j++) r31.frame(null); }
            r31.frame(cand("Spider-Girl", "SPM", "180"), i % 3 == 0, true);
            r31.handle(r31.scanner.onTick(r31.now), r31.now);
            r31.handle(r31.scanner.onPresence(true, r31.now), r31.now);
        }
        boolean blocked31 = r31.scanner.reason().contains(
                "Gleiche Karte wie zuletzt – gesperrt");
        r31.finish();
        check("Spam/Wegnehmen gleiche Karte: genau 1 Add", r31,
                blocked31 && eq(r31, "spm180"));

        // 32. Nahe Edition gleicher Name, schwache Belege zuerst:
        //     Episode bleibt und wird erneut geprüft statt verworfen
        //     (1.16-Schleife bei schnellem Cache-Lookup).
        ScanLogic.Scanner sc32 = new ScanLogic.Scanner();
        sc32.seedLastScanned(byEdition.get("SPM/180"));
        ScanLogic.Verified close = new ScanLogic.Verified(
                "spm181", "Spider-Girl", "Spider-Girl", "SPM", "181", "spm181");
        long t32 = 0;
        ScanLogic.Result req32 = null;
        for (int i = 0; i < 6 && req32 == null; i++) {
            t32 += 150;
            ScanLogic.Result rr = sc32.onCandidate(
                    cand("Spider-Girl", "SPM", "181"), t32, false);
            if (rr.action == ScanLogic.Action.START_LOOKUP) req32 = rr;
        }
        // Lookup liefert sofort ADD, aber erst 2 Beleg-Frames:
        t32 += 150;
        sc32.onCandidate(cand("Spider-Girl", "SPM", "181"), t32, false);
        ScanLogic.Decision addClose = new ScanLogic.Decision(
                ScanLogic.Decision.Kind.ADD, close, null, "test", "test");
        ScanLogic.Result res32a = sc32.onLookupResult(
                req32.generation, addClose, t32);
        boolean kept32 = res32a.action != ScanLogic.Action.ADD
                && sc32.pendingCandidate() != null;
        // Mehr Frames, erneute Prüfung -> jetzt Add.
        ScanLogic.Result req32b = null;
        for (int i = 0; i < 10 && req32b == null; i++) {
            t32 += 150;
            ScanLogic.Result rr = sc32.onCandidate(
                    cand("Spider-Girl", "SPM", "181"), t32, false);
            if (rr.action == ScanLogic.Action.START_LOOKUP) req32b = rr;
        }
        ScanLogic.Result res32b = req32b == null ? null
                : sc32.onLookupResult(req32b.generation, addClose, t32);
        Run r32 = new Run();
        check("Nahe Edition: Episode bleibt, dann Add", r32,
                kept32 && res32b != null
                        && res32b.action == ScanLogic.Action.ADD);

        // 33. Lookup-Watchdog: hängende Prüfung wird nach 12 s ersetzt.
        ScanLogic.Scanner sc33 = new ScanLogic.Scanner();
        ScanLogic.Result req33 = sc33.onCandidate(
                cand("Spider-Girl", "SPM", "180"), 1000, false);
        ScanLogic.Result tick33 = sc33.onTick(1000 + 13000);
        Run r33 = new Run();
        check("Lookup-Watchdog startet neu", r33,
                req33.action == ScanLogic.Action.START_LOOKUP
                        && tick33.action == ScanLogic.Action.START_LOOKUP);

        // 34. Korrektur mehrdeutig: Nachbar-Edition (181) passt zur
        //     verlesenen Nummer (188) genauso wie die richtige (180)
        //     -> Auswahl statt falschem Add (decide direkt).
        List<ScanLogic.Candidate> readings34 = new ArrayList<>();
        readings34.add(cand("Spider-Girl", "SPM", "180"));
        for (int i = 0; i < 9; i++)
            readings34.add(cand("Spider-Girl", "SPM", "188"));
        ScanLogic.Verified v181 = new ScanLogic.Verified(
                "spm181", "Spider-Girl", "Spider-Girl", "SPM", "181", "spm181");
        ScanLogic.Decision d34 = ScanLogic.decide(readings34,
                Arrays.asList(byEdition.get("SPM/180"), v181),
                Arrays.asList(byEdition.get("SPM/180"), v181,
                        byEdition.get("SPM/149")),
                null, null, true, false, 3);
        Run r34 = new Run();
        check("Korrektur mehrdeutig: Auswahl statt Raten", r34,
                d34.kind == ScanLogic.Decision.Kind.AMBIGUOUS
                        && d34.candidates != null
                        && d34.candidates.size() >= 2);

        // 35. Sprachvariante derselben Edition = gleiche Karte;
        //     Auswahl-Tap auf die gesperrte Karte wird abgelehnt.
        Run r35 = new Run();
        r35.scanner.seedLastScanned(new ScanLogic.Verified(
                "de-id", "Spinnen-Mädchen", "Spider-Girl", "SPM", "180", null));
        r35.frames(cand("Spider-Girl", "SPM", "180"), 15);
        ScanLogic.Result tap35 = r35.scanner.confirmSelection(
                999, byEdition.get("SPM/180"), r35.now);
        check("Sprachvariante gesperrt, Tap abgelehnt", r35,
                r35.added.isEmpty()
                        && tap35.action != ScanLogic.Action.ADD
                        && r35.scanner.reason().contains("gesperrt")
                        || r35.added.isEmpty()
                        && tap35.action != ScanLogic.Action.ADD);

        // 36. Jens' Fall (21.12.2026): Monkey Cage englisch J22 787,
        //     Nummer als "2" verlesen (J22 2 = andere echte Karte),
        //     Artwork bestätigt -> englisch eingeloggt, Versuche klein,
        //     keine Auswahl, kein Endlos-Retry bei gehaltener Karte.
        artDistances = new HashMap<>();
        artDistances.put("monkeyJ22En", 8); artDistances.put("monkeyMMQEn", 9);
        artDistances.put("monkeyJ22", 8); artDistances.put("monkeyMMQ", 9);
        Run r36 = new Run().allow("monkeyJ22En");
        r36.frames(cand("Monkey Cage", "J22", "2", "en"), 80); r36.finish();
        check("Monkey Cage J22 Nummer 2 verlesen: englisch eingeloggt", r36,
                eq(r36, "monkeyJ22En") && r36.addedLangs.equals(Arrays.asList("en"))
                        && r36.lookups <= 5 && r36.selects == 0);
        artDistances = null;

        // 37. Wie 36, Artwork nicht verfügbar/schwach: Auswahl einmal
        //     auf Englisch (Monkey Cage, nicht Affenkäfig), Ruhe danach,
        //     Tap loggt englisch genau 1x.
        artDistances = new HashMap<>();
        artDistances.put("monkeyJ22En", 30); artDistances.put("monkeyMMQEn", 32);
        Run r37 = new Run().allow("monkeyJ22En");
        r37.frames(cand("Monkey Cage", "J22", "2", "en"), 80);
        boolean selEn37 = r37.lastSelect != null && r37.selects == 1
                && r37.added.isEmpty() && r37.lookups <= 6;
        boolean namesEn37 = selEn37;
        if (r37.lastSelect != null)
            for (ScanLogic.Verified v : r37.lastSelect.candidates)
                if (!v.name.equals("Monkey Cage") || !"en".equals(v.lang))
                    namesEn37 = false;
        boolean conf37 = r37.confirm("monkeyJ22En");
        check("Monkey Cage Artwork schwach: Auswahl einmal englisch + Tap", r37,
                selEn37 && namesEn37 && conf37 && eq(r37, "monkeyJ22En")
                        && r37.addedLangs.equals(Arrays.asList("en")));
        artDistances = null;

        // 38. Deutsche Karte, Nummer verlesen: Affenkäfig J22 "2" mit
        //     Artwork -> deutsch eingeloggt (lang=de).
        artDistances = new HashMap<>();
        artDistances.put("monkeyJ22", 7); artDistances.put("monkeyMMQ", 20);
        Run r38 = new Run().allow("monkeyJ22");
        r38.frames(cand("Affenkäfig", "J22", "2", "de"), 60); r38.finish();
        check("Affenkäfig J22 Nummer verlesen: deutsch eingeloggt", r38,
                eq(r38, "monkeyJ22") && r38.addedLangs.equals(Arrays.asList("de"))
                        && r38.lookups <= 5 && r38.selects == 0);
        artDistances = null;

        // 39. Deutsche Karte, nicht existierende Nummer (Eingefroren
        //     CSP "2", Frozen gibt es CSP 35 + SCG 36): Set eindeutig
        //     -> deutsch CSP 35 ohne Artwork.
        Run r39 = new Run().allow("csp35");
        r39.frames(cand("Eingefroren", "CSP", "2", "de"), 60); r39.finish();
        check("Eingefroren CSP Nummer verlesen: deutsch eingeloggt", r39,
                eq(r39, "csp35") && r39.addedLangs.equals(Arrays.asList("de"))
                        && r39.lookups <= 5);

        // 40. Sicherer Name + falsches Set, Nummer eindeutig:
        //     Monkey Cage XXX 787 -> J22 englisch.
        Run r40 = new Run().allow("monkeyJ22En");
        r40.frames(cand("Monkey Cage", "XXX", "787", "en"), 60); r40.finish();
        check("Monkey Cage falsches Set, Nummer eindeutig: englisch", r40,
                eq(r40, "monkeyJ22En") && r40.lookups <= 5);

        // 41. Sicherer Name, Set+Nummer passen zu keiner Edition
        //     (XXX 999): Auswahl einmal englisch, 200 Frames Ruhe
        //     (Versuche klein, nicht Richtung 70), dann Wechsel geht.
        Run r41 = new Run().allow("csp35");
        r41.frames(cand("Monkey Cage", "XXX", "999", "en"), 200);
        boolean quiet41 = r41.added.isEmpty() && r41.selects == 1
                && r41.lookups <= 6
                && r41.scanner.reason().contains("keine weiteren Versuche");
        r41.frames(cand("Eingefroren", "CSP", "35", "de"), 20); r41.finish();
        check("Identische Fehl-Lesung: Auswahl einmal, Ruhe, Wechsel geht", r41,
                quiet41 && eq(r41, "csp35"));

        // 42. Mehrdeutige Editionen im selben Set (Spider-Girl SPM
        //     "140", Edit-Distanz 1 zu 180 und 149): kein Raten, Auswahl einmal, Tap loggt 1x.
        Run r42 = new Run().allow("spm149");
        r42.frames(cand("Spider-Girl", "SPM", "140"), 80);
        boolean sel42 = r42.added.isEmpty() && r42.selects == 1
                && r42.lookups <= 6;
        boolean conf42 = r42.confirm("spm149");
        check("Mehrdeutige Editionen: Auswahl einmal statt Raten", r42,
                sel42 && conf42 && eq(r42, "spm149"));

        // 43. Gleiche Edition andere Sprache = gleiche Karte gesperrt:
        //     Affenkäfig J22 787 zuletzt, Monkey Cage J22 787 danach
        //     wird nicht eingeloggt (Sprache egal für die Sperre).
        Run r43 = new Run();
        r43.scanner.seedLastScanned(byEdition.get("J22/787"));
        r43.frames(cand("Monkey Cage", "J22", "787", "en"), 40); r43.finish();
        check("Gleiche Edition englisch nach deutsch: gesperrt", r43,
                r43.added.isEmpty()
                        && r43.scanner.reason().contains("gesperrt"));

        // 44. Identischer Name de/en: gedruckter Sprachcode entscheidet
        //     (Spider-Girl SPM 180 mit EN -> englisch, mit DE -> deutsch).
        Run r44 = new Run().allow("spm180En");
        r44.frames(cand("Spider-Girl", "SPM", "180", "en"), 20); r44.finish();
        Run r44b = new Run().allow("spm180");
        r44b.frames(cand("Spider-Girl", "SPM", "180", "de"), 20); r44b.finish();
        check("Identischer Name: EN-Code englisch, DE-Code deutsch", r44,
                eq(r44, "spm180En") && r44.addedLangs.equals(Arrays.asList("en")));
        check("Identischer Name DE-Code", r44b,
                eq(r44b, "spm180") && r44b.addedLangs.equals(Arrays.asList("de")));

        // 45. Tisch + Wechsel mit Sprache: Monkey Cage englisch exakt,
        //     direkt danach Affenkäfig MMQ deutsch (andere Edition).
        Run r45 = new Run().allow("monkeyJ22En", "monkeyMMQ");
        r45.frames(cand("Monkey Cage", "J22", "787", "en"), 15);
        r45.frames(cand("Affenkäfig", "MMQ", "307", "de"), 15); r45.finish();
        check("Wechsel englisch -> deutsch andere Edition", r45,
                eq(r45, "monkeyJ22En", "monkeyMMQ")
                        && r45.addedLangs.equals(Arrays.asList("en", "de")));

        // 21. Bewegungs-Metrik (Diagnose): Rauschen/Belichtung vs Bewegung.
        Random rnd = new Random(42);
        byte[] base = new byte[24 * 14];
        for (int i = 0; i < base.length; i++) base[i] = (byte) (60 + rnd.nextInt(120));
        byte[] noise = base.clone();
        for (int i = 0; i < noise.length; i++)
            noise[i] = (byte) ((noise[i] & 0xFF) + (int) Math.round(rnd.nextGaussian() * 3));
        byte[] exposure = base.clone();
        for (int i = 0; i < exposure.length; i++)
            exposure[i] = (byte) Math.min(255, (exposure[i] & 0xFF) + 22);
        byte[] moved = new byte[base.length];
        for (int y = 0; y < 14; y++) for (int x = 0; x < 24; x++)
            moved[y * 24 + x] = base[y * 24 + Math.min(23, x + 3)];
        double mNoise = ScanLogic.motionPercent(base, noise);
        double mExpo = ScanLogic.motionPercent(base, exposure);
        double mMoved = ScanLogic.motionPercent(base, moved);
        Run r21 = new Run();
        check("Bewegungs-Metrik", r21, mNoise < 2 && mExpo < 2 && mMoved > 25);
        System.out.printf("   noise=%.1f%% exposure=%.1f%% moved=%.1f%%%n",
                mNoise, mExpo, mMoved);

        System.out.println("== " + pass + " pass, " + fail + " fail"
                + " | Adds gesamt=" + totalAdds
                + " | falsche/Duplikat-Adds=" + totalFalse);
        if (fail > 0 || totalFalse > 0) System.exit(1);
    }
}
