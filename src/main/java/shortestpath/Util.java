package shortestpath;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.BiConsumer;
import java.util.stream.Stream;

/**
 * General utility helpers for I/O and primitive array manipulation used by the
 * shortest path plugin.
 */
public class Util
{
	/**
	 * Reads a bundled TSV resource line by line, invoking {@code row} for
	 * every non-empty, non-{@code #}-comment line with the raw line and its
	 * keep-arity tab-split columns ({@code split("\t", -1)}). The resource is
	 * resolved from an absolute classpath path ({@code "/name.tsv"}) anchored
	 * on {@code Util.class} — identical to each caller's own
	 * {@code *.class.getResourceAsStream} lookup for {@code /}-prefixed
	 * paths. A missing resource throws {@link NullPointerException}; an I/O
	 * failure propagates to the caller so each call site keeps its own error
	 * posture.
	 *
	 * @param path the absolute classpath path of the resource to read.
	 * @param row  consumer invoked once per visited row with the line and its
	 *             columns.
	 * @throws IllegalArgumentException if {@code path} is not absolute.
	 * @throws IOException if an I/O error occurs while reading.
	 */
	public static void each(String path, BiConsumer<String, String[]> row)
	{
		try
		{
			resourceString(path).lines().filter(line -> !line.isEmpty() && !line.startsWith("#"))
				.forEach(line -> row.accept(line, line.split("\t", -1)));
		}
		catch (RuntimeException e)
		{
			throw new IllegalStateException("failed to load " + path, e);
		}
	}

	/**
	 * Reads an entire bundled resource into a UTF-8 {@link String}. Absolute
	 * classpath paths only; a missing resource throws
	 * {@link NullPointerException} and an I/O failure propagates to the
	 * caller.
	 *
	 * @param path the absolute classpath path of the resource to read.
	 * @return the resource contents decoded as UTF-8.
	 * @throws IllegalArgumentException if {@code path} is not absolute.
	 * @throws IOException if an I/O error occurs while reading.
	 */
	public static String resourceString(String path)
	{
		if (!path.startsWith("/"))
		{
			throw new IllegalArgumentException("resource path must be absolute: " + path);
		}
		try (InputStream in = Util.class.getResourceAsStream(path))
		{
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		catch (IOException e)
		{
			throw new UncheckedIOException(e);
		}
	}

	/**
	 * Concatenates the contents of multiple {@code int[]} arrays into one
	 * contiguous array.
	 * {@code null} elements in {@code arrays} are skipped. If all arrays are
	 * {@code null} or empty, {@code null}
	 * is returned (this mirrors the existing behavior relied upon by callers).
	 *
	 * @param arrays an array of {@code int[]} segments to concatenate (may contain
	 *               {@code null}).
	 * @return a new combined array, or {@code null} if there are no elements to
	 * copy.
	 */
	public static int[] concatenate(int[][] arrays)
	{
		int[] array = Stream.of(arrays).filter(Objects::nonNull).flatMapToInt(Arrays::stream).toArray();
		return array.length == 0 ? null : array;
	}
}
