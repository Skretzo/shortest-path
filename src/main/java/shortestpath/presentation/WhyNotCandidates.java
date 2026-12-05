package shortestpath.presentation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import lombok.AllArgsConstructor;
import lombok.Getter;
import shortestpath.PrimitiveIntHashMap;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.TransportAvailability;
import shortestpath.transport.Journeys;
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
	 * The choices within {@code radius} tiles of map tile ({@code x}, {@code y}), nearest first, at
	 * most {@code max}. {@code offered} leaves out transports nobody on this world could use.
	 * Journeys with the same name are one choice, such as two ships "to here" from different piers.
	 */
	public static List<Choice> near(int x, int y, int radius, PrimitiveIntHashMap<Transport[]> transports,
		Transport[] teleports, Predicate<Transport> offered, int max)
	{
		Map<String, Group> groups = new HashMap<>();
		for (Transport teleport : teleports)
		{
			if (teleport == null || teleport.getDestination() == Transport.UNDEFINED_DESTINATION
				|| !offered.test(teleport)) continue;
			int distance = distance(x, y, teleport.getDestination());
			if (distance <= radius) add(groups, RouteChoices.label(teleport), false, teleport, distance);
		}
		for (int origin : transports.keys())
		{
			if (origin == Transport.UNDEFINED_ORIGIN) continue;
			int fromHere = distance(x, y, origin);
			for (Transport transport : transports.getOrDefault(origin, TransportAvailability.EMPTY_TRANSPORTS))
			{
				if (transport == null || transport.getType() == null || transport.getType().isTeleport()
					|| transport.getDestination() == Transport.UNDEFINED_DESTINATION
					|| !Journeys.isJourney(transport) || !offered.test(transport)) continue;
				// Plain transports have their own names; fairy rings, ships and the like share their type's.
				boolean named = transport.getType() == TransportType.TRANSPORT;
				String type = typeName(transport.getType());
				int toHere = distance(x, y, transport.getDestination());
				if (toHere <= radius)
					add(groups, named ? RouteChoices.label(transport) : type + " to here", false, transport, toHere);
				if (fromHere <= radius)
					add(groups, named ? RouteChoices.label(transport) : type + " from here", true, transport, fromHere);
			}
		}
		return groups.values().stream()
			.sorted(Comparator.comparingInt((Group group) -> group.distance).thenComparing(group -> group.name))
			.limit(max)
			.map(group -> new Choice(group.name, List.copyOf(group.transports), group.distance, group.leaving))
			.collect(Collectors.toList());
	}

	/** The transports gathered so far for one choice. */
	private static final class Group
	{
		private final String name;
		private final boolean leaving;
		private final List<Transport> transports = new ArrayList<>();
		private int distance = Integer.MAX_VALUE;

		Group(String name, boolean leaving)
		{
			this.name = name;
			this.leaving = leaving;
		}
	}

	private static void add(Map<String, Group> groups, String name, boolean leaving, Transport transport, int distance)
	{
		Group group = groups.computeIfAbsent(name + (leaving ? "|from" : "|to"), key -> new Group(name, leaving));
		group.transports.add(transport);
		group.distance = Math.min(group.distance, distance);
	}

	/** Chebyshev distance from ({@code x}, {@code y}) to {@code point}, ignoring the plane. */
	private static int distance(int x, int y, int point)
	{
		return Math.max(Math.abs(WorldPointUtil.unpackWorldX(point) - x), Math.abs(WorldPointUtil.unpackWorldY(point) - y));
	}

	/** "FAIRY_RING" as "Fairy ring". */
	static String typeName(TransportType type)
	{
		String words = type.name().toLowerCase().replace('_', ' ');
		return Character.toUpperCase(words.charAt(0)) + words.substring(1);
	}
}
