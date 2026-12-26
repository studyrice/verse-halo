package dev.versehalo;

import java.util.*;

/** Guesses a song's mood from its words, to color the lyrics. It reads the lyrics; it can't hear the music. */
final class Mood {
    private static final int SAD = 0x5C8CFF, HYPE = 0xFF4D4D, LOVE = 0xFF7AB6, HAPPY = 0xFFC857;
    private static final int[] COLORS = {SAD, HYPE, LOVE, HAPPY};
    // ponytail: English word lists; other languages are read through their translation
    private static final List<Set<String>> WORDS = List.of(
        words("cry crying cried tears alone lonely lost miss missing goodbye pain hurt hurts broken sorry die dying gone empty cold sad"),
        words("party dance jump fight fire money gang bang crazy loud turnt lit wild power run"),
        words("love loving loved lover heart kiss darling honey forever yours"),
        words("happy smile smiling sunshine sun laugh joy bright summer celebrate alright free"));

    private static Set<String> words(String list) { return Set.of(list.split(" ")); }

    /** Lines sung three or more times: the hook, give or take. */
    static Set<String> chorus(List<String> texts) {
        Map<String, Integer> times = new HashMap<>();
        for (String text : texts) if (!text.isBlank()) times.merge(text, 1, Integer::sum);
        times.values().removeIf(n -> n < 3);
        return times.keySet();
    }

    /** The color for these lines of text, or -1 if no mood stands out. */
    static int color(List<String> texts, long sungMillis) {
        int[] hits = new int[COLORS.length];
        int total = 0, best = 0;
        for (String text : texts)
            for (String word : text.toLowerCase(Locale.ROOT).split("[^a-z']+")) {
                if (word.isEmpty()) continue;
                total++;
                for (int mood = 0; mood < hits.length; mood++)
                    if (WORDS.get(mood).contains(word)) hits[mood]++;
            }
        for (int mood = 1; mood < hits.length; mood++) if (hits[mood] > hits[best]) best = mood;
        if (hits[best] >= 3) return COLORS[best];
        // no telling words, but very fast delivery reads as hype
        return sungMillis > 0 && total * 1000.0 / sungMillis > 3.2 ? HYPE : -1;
    }
}
