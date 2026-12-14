package sune.app.mediadown.index.archive;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import sune.app.mediadown.index.util.Storage;

/**
 * Archive of the data obtained while extracting, to re-extract them later without any requests.
 * <p>
 * A snapshot per archive key, open as a scope on the current thread, into which participants
 * (e.g. the Web) put entries. A recording scope is saved asynchronously on close, only if marked
 * succeeded, so the last successful snapshot is kept. Saving is best effort. Each snapshot is
 * a ZIP file, replaced atomically.
 */
@Component
public final class Archive implements DisposableBean {

	private static final Logger logger = LoggerFactory.getLogger(Archive.class);

	private static final String ENTRY_INFO = "snapshot.properties";
	private static final String FORMAT_VERSION = "1";
	private static final String INFO_PASS = "pass";
	private static final String INFO_SLICES = "slices";
	private static final String INFO_COMPLETE = "complete";
	private static final long SHUTDOWN_TIMEOUT_SECONDS = 30L;

	private static final ThreadLocal<Scope> current = new ThreadLocal<>();

	private static volatile Path directory;
	private static volatile boolean recording;
	private static ExecutorService writer;

	private Archive(
		@Value("${APP_ARCHIVE:off}") String mode,
		@Value("${APP_ARCHIVE_DIR:}") String dir,
		Storage storage // Initialized first
	) {
		Path path = dir.isBlank() ? Storage.directory().resolve("archive") : Path.of(dir);
		configure(path, "on".equalsIgnoreCase(mode.strip()));
		logger.info("Archive: directory='{}', recording={}", path, recording);
	}

	/** Snapshots are replayed from {@code dir} even if not recording. */
	public static synchronized void configure(Path dir, boolean record) {
		directory = Objects.requireNonNull(dir).toAbsolutePath();
		recording = record;

		if(writer == null) {
			writer = Executors.newSingleThreadExecutor((r) -> {
				Thread thread = new Thread(r, "Archive-Writer");
				thread.setDaemon(true);
				return thread;
			});
		}
	}

	public static synchronized void shutdown() {
		if(writer == null) {
			return;
		}

		writer.shutdown();

		try {
			if(!writer.awaitTermination(SHUTDOWN_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
				logger.warn("Archive writer did not finish in time, pending snapshots are lost");
			}
		} catch(InterruptedException ex) {
			Thread.currentThread().interrupt();
		}

		writer = null;
	}

	public static void awaitWrites() throws Exception {
		ExecutorService executor;

		synchronized(Archive.class) {
			executor = writer;
		}

		if(executor != null) {
			executor.submit(() -> {}).get();
		}
	}

	private static synchronized void submit(Runnable task) {
		if(writer != null) {
			writer.execute(task);
		}
	}

	private static Path file(URI key) {
		String host = Optional.ofNullable(key.getHost()).orElse("_");
		String hash = sha256(key.toString());
		return directory.resolve(host).resolve(hash.substring(0, 2)).resolve(hash + ".zip");
	}

	private static String sha256(String value) {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
		} catch(Exception ex) {
			throw new IllegalStateException(ex);
		}
	}

	/**
	 * Where a snapshot continues: the snapshot of a pass of several claims grows by one slice a claim.
	 *
	 * @param pass  the pass's identifier
	 * @param slice the number of the slices the snapshot holds already
	 */
	public static final record Resume(String pass, int slice) {

		public Resume {
			Objects.requireNonNull(pass);

			if(slice < 0) {
				throw new IllegalArgumentException("Negative slice: " + slice);
			}
		}
	}

	/** @return {@code null} if not recording */
	public static Scope record(URI key) {
		return record(key, null);
	}

	/**
	 * A snapshot that continues the saved one of the same pass and slice, otherwise it starts anew,
	 * and is then not complete unless it is the first slice.
	 *
	 * @return {@code null} if not recording
	 */
	public static Scope record(URI key, Resume resume) {
		if(!recording || directory == null) {
			return null;
		}

		Objects.requireNonNull(key);
		Path file = file(key);
		Map<String, byte[]> entries = new LinkedHashMap<>();
		Map<String, String> info = new LinkedHashMap<>();

		if(resume != null) {
			boolean complete = resume.slice() == 0;

			if(resume.slice() > 0) {
				try {
					Scope saved = read(key, file);

					if(resume.pass().equals(saved.info(INFO_PASS))
							&& Integer.toString(resume.slice()).equals(saved.info(INFO_SLICES))) {
						entries.putAll(saved.entries);
						complete = Boolean.parseBoolean(saved.info(INFO_COMPLETE));
					}
				} catch(IOException ex) {
					// Starts anew
				}
			}

			info.put(INFO_PASS, resume.pass());
			info.put(INFO_SLICES, Integer.toString(resume.slice() + 1));
			info.put(INFO_COMPLETE, Boolean.toString(complete));
		}

		return Scope.open(new Scope(key, file, false, null, entries, info));
	}

	/** @return {@code null} if there is no valid snapshot */
	public static Scope replay(URI key) {
		if(directory == null) {
			return null;
		}

		Path file = file(Objects.requireNonNull(key));

		try {
			return Scope.open(read(key, file));
		} catch(NoSuchFileException ex) {
			return null;
		} catch(IOException ex) {
			logger.warn("Invalid snapshot of {}: {}", key, ex.toString());
			return null;
		}
	}

	public static Scope current() {
		return current.get();
	}

	/** Marks the current scope to be saved on close. */
	public static void markSucceeded() {
		Scope scope = current.get();

		if(scope != null) {
			scope.succeeded = true;
		}
	}

	private static void write(Scope scope) {
		Path file = scope.file;
		Path temp = null;

		try {
			Files.createDirectories(file.getParent());
			temp = Files.createTempFile(file.getParent(), file.getFileName().toString(), ".tmp");

			try(ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(temp)))) {
				Properties info = new Properties();
				info.setProperty("version", FORMAT_VERSION);
				info.setProperty("key", scope.key.toString());
				info.setProperty("capturedAt", scope.capturedAt.toString());
				scope.info.forEach(info::setProperty);
				zip.putNextEntry(new ZipEntry(ENTRY_INFO));
				info.store(zip, null);
				zip.closeEntry();

				for(Map.Entry<String, byte[]> entry : scope.entries.entrySet()) {
					zip.putNextEntry(new ZipEntry(entry.getKey()));
					zip.write(entry.getValue());
					zip.closeEntry();
				}
			}

			try {
				Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
			} catch(AtomicMoveNotSupportedException ex) {
				Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
			}
		} catch(Exception ex) {
			logger.warn("Failed to save the snapshot of {}: {}", scope.key, ex.toString());

			if(temp != null) {
				try {
					Files.deleteIfExists(temp);
				} catch(IOException ignored) {
					// Ignore
				}
			}
		}
	}

	private static Scope read(URI key, Path file) throws IOException {
		if(!Files.exists(file)) {
			throw new NoSuchFileException(file.toString());
		}

		try(ZipFile zip = new ZipFile(file.toFile())) {
			ZipEntry infoEntry = zip.getEntry(ENTRY_INFO);

			if(infoEntry == null) {
				throw new IOException("Missing " + ENTRY_INFO);
			}

			Properties info = new Properties();

			try(InputStream stream = zip.getInputStream(infoEntry)) {
				info.load(stream);
			}

			if(!FORMAT_VERSION.equals(info.getProperty("version"))) {
				throw new IOException("Unsupported version: " + info.getProperty("version"));
			}

			if(!key.toString().equals(info.getProperty("key"))) {
				throw new IOException("Different key"); // Hash collision
			}

			Map<String, byte[]> entries = new LinkedHashMap<>();

			for(Enumeration<? extends ZipEntry> it = zip.entries(); it.hasMoreElements();) {
				ZipEntry entry = it.nextElement();

				if(entry.isDirectory() || ENTRY_INFO.equals(entry.getName())) {
					continue;
				}

				try(InputStream stream = zip.getInputStream(entry)) {
					entries.put(entry.getName(), stream.readAllBytes());
				}
			}

			Instant capturedAt = Instant.parse(info.getProperty("capturedAt"));
			Map<String, String> attributes = new LinkedHashMap<>();

			for(String name : List.of(INFO_PASS, INFO_SLICES, INFO_COMPLETE)) {
				if(info.getProperty(name) != null) {
					attributes.put(name, info.getProperty(name));
				}
			}

			return new Scope(key, file, true, capturedAt, entries, attributes);
		}
	}

	@Override
	public void destroy() {
		shutdown();
	}

	public static final class Scope implements AutoCloseable {

		private final URI key;
		private final Path file;
		private final boolean replay;
		private final Map<String, byte[]> entries;
		private final Map<String, String> info;
		private final Map<Class<?>, Object> attachments = new HashMap<>();
		private Instant capturedAt;
		private Scope previous;
		private boolean succeeded;
		private boolean closed;

		private Scope(
			URI key,
			Path file,
			boolean replay,
			Instant capturedAt,
			Map<String, byte[]> entries,
			Map<String, String> info
		) {
			this.key = key;
			this.file = file;
			this.replay = replay;
			this.capturedAt = capturedAt;
			this.entries = entries;
			this.info = info;
		}

		private static Scope open(Scope scope) {
			scope.previous = current.get();
			current.set(scope);
			return scope;
		}

		/** Ignored once closed. */
		public void put(String name, byte[] data) {
			if(replay) {
				throw new IllegalStateException("Replaying scope");
			}

			if(!closed) {
				entries.put(Objects.requireNonNull(name), Objects.requireNonNull(data));
			}
		}

		public byte[] get(String name) {
			return entries.get(name);
		}

		/** @return in the order they were put */
		public List<String> names() {
			return Collections.unmodifiableList(new ArrayList<>(entries.keySet()));
		}

		/** @return the slice of a pass the snapshot holds up to, {@code null} if it is not of a pass */
		public Resume position() {
			String pass = info.get(INFO_PASS);
			String slices = info.get(INFO_SLICES);
			return pass != null && slices != null ? new Resume(pass, Integer.parseInt(slices)) : null;
		}

		/** @return whether the snapshot holds all the slices of its pass, a plain snapshot is complete */
		public boolean isComplete() {
			return !info.containsKey(INFO_COMPLETE) || Boolean.parseBoolean(info.get(INFO_COMPLETE));
		}

		private String info(String name) {
			return info.get(name);
		}

		/** @return the participant's own state of this scope, created on first use */
		public <T> T attachment(Class<T> type, Supplier<T> factory) {
			return type.cast(attachments.computeIfAbsent(type, (_) -> factory.get()));
		}

		public URI key() {
			return key;
		}

		public boolean isReplay() {
			return replay;
		}

		/** @return {@code null} if recording */
		public Instant capturedAt() {
			return replay ? capturedAt : null;
		}

		@Override
		public void close() {
			if(closed) {
				return;
			}

			closed = true;

			if(previous != null) {
				current.set(previous);
			} else {
				current.remove();
			}

			if(!replay && succeeded && !entries.isEmpty()) {
				capturedAt = Instant.now();
				submit(() -> write(this));
			}
		}
	}

	public static final class MissException extends IOException {

		private static final long serialVersionUID = 4283371027453106513L;

		public MissException(URI key, String what) {
			super("Not in the snapshot of " + key + ": " + what);
		}
	}
}
