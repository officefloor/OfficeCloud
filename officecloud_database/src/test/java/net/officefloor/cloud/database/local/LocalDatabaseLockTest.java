package net.officefloor.cloud.database.local;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests the lock left by a {@link LocalDatabase} stopped without warning is
 * released, and one that is held is not.
 *
 * @author Daniel Sagenschneider
 */
public class LocalDatabaseLockTest {

	private static final String REST = "\n/data\n1798138581\n5497\n/socket\n127.0.0.1\n  9614286         0\nready   \n";

	@TempDir
	Path directory;

	private Path data;

	private Path lock;

	@BeforeEach
	public void setup() {
		this.data = this.directory.resolve("data");
		this.lock = this.directory.resolve("postmaster.pid");
	}

	/**
	 * This test's own process has the number, as another program does once a
	 * container is started again.
	 */
	@Test
	public void anotherProgramHasTheNumber() throws Exception {
		Files.writeString(this.lock, ProcessHandle.current().pid() + REST);
		LocalDatabase.releaseStaleLock(this.lock, this.data);
		assertEquals(Integer.MAX_VALUE + REST, Files.readString(this.lock),
				"Should replace only the number, for PostgreSQL to check the rest");
		assertTrue(ProcessHandle.of(Integer.MAX_VALUE).isEmpty(), "Should be the number of no process");
	}

	@Test
	public void serverHoldsIt() throws Exception {

		// Stands in for the server, as its command names its data
		Process server = new ProcessBuilder("sh", "-c", "read line", "postgres", "-D", this.data.toString()).start();
		try {
			String held = server.pid() + REST;
			Files.writeString(this.lock, held);
			LocalDatabase.releaseStaleLock(this.lock, this.data);
			assertEquals(held, Files.readString(this.lock), "Should leave a lock that is held");
		} finally {
			server.destroy();
			server.waitFor();
		}
	}

	@Test
	public void noProcessHasTheNumber() throws Exception {
		String stale = Integer.MAX_VALUE + REST;
		Files.writeString(this.lock, stale);
		LocalDatabase.releaseStaleLock(this.lock, this.data);
		assertEquals(stale, Files.readString(this.lock), "Should leave it for PostgreSQL to find stale");
	}

	@Test
	public void notANumber() throws Exception {
		Files.writeString(this.lock, "");
		LocalDatabase.releaseStaleLock(this.lock, this.data);
		assertEquals("", Files.readString(this.lock), "Should leave it for PostgreSQL to say what is wrong");
	}

	@Test
	public void noLock() throws Exception {
		LocalDatabase.releaseStaleLock(this.lock, this.data);
		assertFalse(Files.exists(this.lock), "Should not make a lock");
	}

}
