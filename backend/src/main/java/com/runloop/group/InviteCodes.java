package com.runloop.group;

import java.security.SecureRandom;

/**
 * Invite codes for run groups, e.g. "K7QM2XPA".
 *
 * Whoever holds a code may join the group: the code is the permission, so it must be
 * unguessable. SecureRandom (not Random) makes that true: Random's next values can be
 * worked out from a few earlier ones; SecureRandom's can't.
 */
public final class InviteCodes {

	/**
	 * 31 characters people can read aloud and type without mistakes: digits 2-9 and A-Z
	 * without 0/O and 1/I/L. Uppercase only, so a code is never case-sensitive to the user.
	 */
	public static final String ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ";

	/** 31^8 ≈ 8.5 × 10^11 possible codes. */
	public static final int LENGTH = 8;

	// One instance for the whole app: SecureRandom is thread-safe, and seeding it is the slow part
	private static final SecureRandom RANDOM = new SecureRandom();

	private InviteCodes() {
	}

	/**
	 * A fresh random code. Not checked for uniqueness: the caller retries if
	 * run_groups_invite_code_key rejects it (or checks existsByInviteCode first).
	 */
	public static String generate() {
		StringBuilder code = new StringBuilder(LENGTH);
		for (int i = 0; i < LENGTH; i++) {
			code.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
		}
		return code.toString();
	}
}
