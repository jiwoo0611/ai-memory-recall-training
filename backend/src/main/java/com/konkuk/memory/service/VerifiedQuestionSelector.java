package com.konkuk.memory.service;

import com.konkuk.memory.entity.Question.Difficulty;
import com.konkuk.memory.service.GeminiQuestionGenerationClient.GeneratedQuestion;
import java.util.*;

/** Bounded deterministic search. PASS eligibility is checked separately against persisted attempts. */
public final class VerifiedQuestionSelector {
    public record Item(String id, GeneratedQuestion question) {}
    private static final Map<Difficulty,Integer> TARGET = Map.of(Difficulty.EASY,5,Difficulty.MEDIUM,4,Difficulty.HARD,1);
    public static Map<Difficulty,Integer> missing(List<Item> selected) {
        var result = new EnumMap<Difficulty,Integer>(Difficulty.class); result.putAll(TARGET);
        selected.forEach(i -> result.compute(i.question().difficulty(), (k,n) -> Math.max(0,n-1)));
        return result;
    }
    public static List<Item> select(List<Item> eligible) {
        var ranked = eligible.stream().sorted(Comparator.<Item>comparingInt(i -> i.question().qualityScore()).reversed().thenComparing(Item::id)).limit(45).toList();
        var search = new Search(ranked); search.visit(0,new ArrayList<>()); return List.copyOf(search.best);
    }
    private static final class Search {
        final List<Item> items; List<Item> best = List.of(); int visits;
        Search(List<Item> items) { this.items=items; }
        void visit(int index,List<Item> chosen) {
            if (++visits>100_000 || best.size()==10) return;
            if (chosen.size()>best.size()) best=List.copyOf(chosen);
            if (index==items.size() || chosen.size()+items.size()-index<=best.size()) return;
            Item item=items.get(index);
            if (missing(chosen).get(item.question().difficulty())>0 && chosen.stream().noneMatch(i -> GeminiQuestionGenerationClient.duplicate(i.question(),item.question()))) {
                chosen.add(item); visit(index+1,chosen); chosen.remove(chosen.size()-1);
            }
            visit(index+1,chosen);
        }
    }
}
