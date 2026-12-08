package com.runloop.user;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Database access for User. Spring generates the implementation at startup;
 * JpaRepository supplies save, findById, delete, etc.
 */
public interface UserRepository extends JpaRepository<User, UUID> {

	/**
	 * Exact match on the stored (lowercase) email. Pass the input through
	 * User.normalizeEmail first, or "Foo@x.com" won't find "foo@x.com".
	 */
	Optional<User> findByEmail(String email);

}
