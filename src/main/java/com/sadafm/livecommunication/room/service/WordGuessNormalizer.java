package com.sadafm.livecommunication.room.service;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

public final class WordGuessNormalizer {
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern EDGE_PUNCTUATION = Pattern.compile("^[\\p{P}\\p{S}\\s]+|[\\p{P}\\p{S}\\s]+$");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private WordGuessNormalizer() {
    }

    public static String normalize(String value) {
        String decomposed = Normalizer.normalize(value, Normalizer.Form.NFKD);
        return WHITESPACE.matcher(EDGE_PUNCTUATION.matcher(MARKS.matcher(decomposed).replaceAll("")).replaceAll(""))
                .replaceAll(" ").toLowerCase(Locale.ROOT);
    }

    public static List<String> hintMasks(String value) {
        int[] characters = value.strip().replaceAll("\\s+", " ").codePoints().toArray();
        List<Integer> wordStarts = new ArrayList<>();
        List<Integer> consonants = new ArrayList<>();
        List<Integer> vowels = new ArrayList<>();
        boolean atWordStart = true;
        for (int index = 0; index < characters.length; index++) {
            int character = characters[index];
            if (Character.isWhitespace(character)) {
                atWordStart = true;
                continue;
            }
            if (!Character.isLetterOrDigit(character)) continue;
            if (atWordStart) wordStarts.add(index);
            int lower = Character.toLowerCase(character);
            if (lower == 'a' || lower == 'e' || lower == 'i' || lower == 'o' || lower == 'u') vowels.add(index);
            else consonants.add(index);
            atWordStart = false;
        }
        List<Integer> revealOrder = new ArrayList<>(wordStarts.size() + consonants.size() + vowels.size());
        revealOrder.addAll(wordStarts);
        Set<Integer> wordStartIndices = new HashSet<>(wordStarts);
        consonants.stream().filter(index -> !wordStartIndices.contains(index)).forEach(revealOrder::add);
        vowels.stream().filter(index -> !wordStartIndices.contains(index)).forEach(revealOrder::add);
        Set<Integer> revealed = new HashSet<>();
        List<String> masks = new ArrayList<>(revealOrder.size() + 1);
        masks.add(mask(characters, revealed));
        for (int index : revealOrder) {
            revealed.add(index);
            masks.add(mask(characters, revealed));
        }
        return List.copyOf(masks);
    }

    private static String mask(int[] characters, Set<Integer> revealed) {
        StringBuilder mask = new StringBuilder();
        for (int index = 0; index < characters.length; index++) {
            int character = characters[index];
            if (Character.isWhitespace(character)) {
                mask.append(" / ");
            } else if (Character.isLetterOrDigit(character) && !revealed.contains(index)) {
                mask.append('_');
            } else {
                mask.appendCodePoint(character);
            }
        }
        return mask.toString();
    }
}
