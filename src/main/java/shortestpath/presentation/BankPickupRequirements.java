package shortestpath.presentation;

import java.util.*;
import java.util.stream.Collectors;
import net.runelite.api.*;
import shortestpath.pathfinder.*;
import shortestpath.requirement.model.TransportItems;

/**
 * Determines what items need to be picked up from the bank for a given path.
 * Multiple transports that connect the same edge are treated as alternatives (OR):
 * if the player can satisfy any one of them, no pickup is needed; otherwise the
 * alternatives the bank can fully supply are shown joined by "or".
 * All item evaluation comes from the {@link TransportEligibility} snapshot captured
 * at refresh time — the same evaluation the pathfinder used — keyed by the transport
 * recorded on each path step rather than re-derived here.
 */
@SuppressWarnings("unused") // Only static methods are used, incorrectly flagged
public final class BankPickupRequirements
{

	/** Combined result of a bank pickup computation: display phrases and item IDs for highlighting. */
	public static class BankPickupResult
	{
		public final List<String> phrases;
		public final Set<Integer> bankItemIds;

		BankPickupResult(List<String> phrases, Set<Integer> bankItemIds)
		{
			this.phrases = phrases;
			this.bankItemIds = bankItemIds;
		}

		/**
		 * Formats a raw {@link BankPickupAnalysis} for display: each group of
		 * alternative pickup maps becomes one phrase joined by " or ", with
		 * identical phrases collapsed (two edges can ask for the same items).
		 */
		public static BankPickupResult format(Client client, BankPickupAnalysis analysis)
		{
			if (analysis == null)
			{
				return null;
			}
			List<String> phrases = new ArrayList<>(new LinkedHashSet<>(
				analysis.pickupAlternatives.stream()
					.map(alternatives -> alternatives.stream()
						.map(items -> formatPickups(client, items))
						.collect(Collectors.joining(" or ")))
					.collect(Collectors.toList())));
			return new BankPickupResult(phrases, analysis.bankItemIds);
		}
	}

	/**
	 * Formats a pickup map (item id to quantity) as a comma-separated, human-readable string.
	 */
	static String formatPickups(Client client, Map<Integer, Long> pickups)
	{
		List<String> parts = new ArrayList<>(pickups.size());
		for (Map.Entry<Integer, Long> entry : pickups.entrySet())
		{
			int itemId = entry.getKey();
			long qty = entry.getValue();
			// A detached item-state service passes no client —
			// degrade to the placeholder name rather than throwing.
			String itemName = client == null ? null : client.getItemDefinition(itemId).getName();
			if (itemName == null || itemName.isEmpty() || "null".equals(itemName))
			{
				itemName = "Unknown item";
			}
			boolean isCurrency = TransportItems.CURRENCIES.contains(itemId);
			if (isCurrency)
			{
				if (qty > 1)
				{
					itemName += " (" + String.format("%,d", qty) + ")";
				}
			}
			else
			{
				itemName = qty + " " + itemName;
			}
			parts.add(itemName);
		}
		return String.join(", ", parts);
	}
}
