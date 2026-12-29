package com.runloop.group;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** InviteCodes alone: no Spring, no database. */
class InviteCodesTest {

	private static final int DRAWS = 10_000;

	@Test
	void codeIsEightCharactersFromTheAlphabet() {
		for (int i = 0; i < 1_000; i++) {
			String code = InviteCodes.generate();
			assertEquals(InviteCodes.LENGTH, code.length(), code);
			for (char c : code.toCharArray()) {
				assertTrue(InviteCodes.ALPHABET.indexOf(c) >= 0, "unexpected character '" + c + "' in " + code);
			}
		}
	}

	@Test
	void alphabetHasNoLookAlikes() {
		for (char lookAlike : "0O1IL".toCharArray()) {
			assertTrue(InviteCodes.ALPHABET.indexOf(lookAlike) < 0, "alphabet contains " + lookAlike);
		}
		assertEquals(31, InviteCodes.ALPHABET.length());
	}

	@Test
	void codesAreUniqueAcrossManyDraws() {
		Set<String> codes = new HashSet<>();
		for (int i = 0; i < DRAWS; i++) {
			codes.add(InviteCodes.generate());
		}
		// Chance of any collision in 10,000 draws from 31^8 codes is about 0.006%
		assertEquals(DRAWS, codes.size());
	}

	@Test
	void everyAlphabetCharacterIsUsed() {
		// 80,000 characters: a character the loop could never pick would show up here
		Set<Character> seen = new HashSet<>();
		for (int i = 0; i < DRAWS; i++) {
			for (char c : InviteCodes.generate().toCharArray()) {
				seen.add(c);
			}
		}
		Set<Character> alphabet = InviteCodes.ALPHABET.chars().mapToObj(c -> (char) c).collect(Collectors.toSet());
		assertEquals(alphabet, seen);
	}
}
