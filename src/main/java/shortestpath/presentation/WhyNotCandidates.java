package shortestpath.presentation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntUnaryOperator;
import java.util.function.Predicate;
import lombok.AllArgsConstructor;
import lombok.Getter;
import shortestpath.PrimitiveIntHashMap;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.TransportAvailability;
import shortestpath.transport.Transport;
import shortestpath.transport.TransportType;

/**
 * What a player may mean by right-clicking a spot on the world map and asking "why not?": the
 * journeys that land there (a teleport, a ship, a fairy ring to here) and the journeys that leave
 * from there (the fairy ring or charter ship here). Each choice groups every way to make that
 * journey, so "Fairy ring to here" covers the rings dialled from every other ring.
 */
public final class WhyNotCandidates
{
	private WhyNotCandidates()
	{
	}

	/** One menu choice: its name and every transport that makes the journey. */
	@AllArgsConstructor
	@Getter
	public static final class Choice
	{
		private final String name;
		private final List<Transport> transports;
		private final int distance;
		/** Whether these journeys leave from the spot, rather than land there. */
		private final boolean leaving;
	}

	/**
	 * The choices within {@code radius} tiles of the drawn map tile ({@code x}, {@code y}), nearest
	 * first, at most {@code max}. {@code drawn} turns a real tile into where the map draws it;
	 * {@code offered} leaves out transports nobody on this world could use.
	 */
	public static List<Choice> near(int x, int y, int radius, IntUnaryOperator drawn,
		PrimitiveIntHashMap<Transport[]> transports, Transport[] teleports, Predicate<Transport> offered, int max)
	{
		Map<String, List<Transport>> groups = new LinkedHashMap<>();
		Map<String, Integer> distances = new LinkedHashMap<>();
		Map<String, String> names = new LinkedHashMap<>();
		for (Transport teleport : teleports)
		{
			if (teleport == null || teleport.getDestination() == Transport.UNDEFINED_DESTINATION
				|| !offered.test(teleport)) continue;
			int distance = distance(x, y, drawn.applyAsInt(teleport.getDestination()));
			if (distance > radius) continue;
			String name = RouteChoices.label(teleport);
			add(groups, distances, names, "teleport|" + name, name, teleport, distance);
		}
		for (int origin : transports.keys())
		{
			if (origin == Transport.UNDEFINED_ORIGIN) continue;
			int fromHere = distance(x, y, drawn.applyAsInt(origin));
			for (Transport transport : transports.getOrDefault(origin, TransportAvailability.EMPTY_TRANSPORTS))
			{
				if (transport == null || transport.getType() == null || transport.getType().isTeleport()
					|| transport.getDestination() == Transport.UNDEFINED_DESTINATION
					|| !RouteChoices.isJourney(transport) || !offered.test(transport)) continue;
				boolean named = transport.getType() == TransportType.TRANSPORT;
				int toHere = distance(x, y, drawn.applyAsInt(transport.getDestination()));
				if (toHere <= radius)
				{
					String name = named ? RouteChoices.label(transport) : typeName(transport.getType()) + " to here";
					add(groups, distances, names, "to|" + transport.getDestination() + "|" + name, name, transport, toHere);
				}
				if (fromHere <= radius)
				{
					String name = named ? RouteChoices.label(transport) : typeName(transport.getType()) + " from here";
					add(groups, distances, names, "from|" + origin + "|" + name, name, transport, fromHere);
				}
			}
		}
		List<Choice> choices = new ArrayList<>();
		Map<String, Boolean> seenNames = new LinkedHashMap<>();
		groups.keySet().stream()
			.sorted(Comparator.comparingInt((String key) -> distances.get(key)).thenComparing(names::get))
			.forEach(key ->
			{
				// Two groups of one name (two ships "to here" from different piers) read as one choice.
				if (choices.size() < max && seenNames.putIfAbsent(names.get(key), true) == null)
					choices.add(new Choice(names.get(key), List.copyOf(groups.get(key)), distances.get(key),
						key.startsWith("from|")));
			});
		return choices;
	}

	private static void add(Map<String, List<Transport>> groups, Map<String, Integer> distances,
		Map<String, String> names, String key, String name, Transport transport, int distance)
	{
		groups.computeIfAbsent(key, k -> new ArrayList<>()).add(transport);
		distances.merge(key, distance, Math::min);
		names.put(key, name);
	}

	/** Chebyshev distance on the drawn map, ignoring the plane; drawn points keep the real plane. */
	private static int distance(int x, int y, int drawn)
	{
		return Math.max(Math.abs(WorldPointUtil.unpackWorldX(drawn) - x), Math.abs(WorldPointUtil.unpackWorldY(drawn) - y));
	}

	/** "FAIRY_RING" as "Fairy ring". */
	static String typeName(TransportType type)
	{
		String words = type.name().toLowerCase().replace('_', ' ');
		return Character.toUpperCase(words.charAt(0)) + words.substring(1);
	}
}
