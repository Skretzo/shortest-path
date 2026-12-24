package shortestpath.pathfinder;

import java.util.*;
import shortestpath.requirement.TransportEligibility;
import shortestpath.requirement.model.TransportItems;
import shortestpath.transport.Transport;
import lombok.AllArgsConstructor;

/**
 * The raw result of the bank-pickup analysis for a path: which pickup
 * requirements the bank can supply at the bank step, as structured data the
 * presentation layer formats into display phrases. Each entry of
 * {@link #pickupAlternatives} is one edge's OR-joined alternatives — a list of
 * item-id to quantity maps that display joins by "or" after formatting each
 * map into an item-name phrase.
 */
@AllArgsConstructor
public class BankPickupAnalysis
{
	public final List<List<Map<Integer, Long>>> pickupAlternatives;
	public final Set<Integer> bankItemIds;

	/**
	 * Walks the remaining path from {@code pathIndex} and collects, per edge whose
	 * item requirements the carried pool does not satisfy, the pickup maps the bank
	 * can fully supply (one map per usable alternative), plus every bank item id a
	 * satisfied plan touches for highlighting. {@code pathIndex} is the route's bank
	 * stop, where {@code targetItems} — the items the target needs on arrival — are
	 * listed too.
	 */
	public static BankPickupAnalysis analyze(
		PathfinderConfig pathfinderConfig,
		List<PathStep> path,
		int pathIndex,
		TransportItems targetItems)
	{
		// The eligibility snapshot captured at refresh time holds the carried/bank
		// pools and answers every item question below; without it there is nothing
		// to show.
		TransportEligibility eligibility = pathfinderConfig.getEligibility();
		List<List<Map<Integer, Long>>> groups = new ArrayList<>();
		Set<Integer> itemIds = new HashSet<>();
		if (eligibility == null)
		{
			return new BankPickupAnalysis(groups, itemIds);
		}
		// Trip-level dedup: an identical pickup map emitted by more than one
		// edge — e.g. the fairy staff every ring now asks for — is shown once.
		Set<Map<Integer, Long>> seenPickups = new HashSet<>();

		// Walk each edge in the remaining path in a single pass.
		for (int i = pathIndex; i < path.size() - 1; i++)
		{
			int stepPoint = path.get(i).getPackedPosition();
			int nextPoint = path.get(i + 1).getPackedPosition();
			BankVisitState banked = path.get(i + 1).getBankVisitState();

			List<Transport> edgeAlternatives = new ArrayList<>();
			// When the step carries the transport the search actually used, that single
			// transport is the edge — destination-matched alternatives (including a
			// no-requirement transport sharing the destination) must not suppress the
			// pickup phrase or bank highlight for the transport the path takes.
			Transport usedTransport = path.get(i + 1).getTransport();
			if (usedTransport != null)
			{
				edgeAlternatives.add(usedTransport);
			}
			else
			{
				TransportAvailability availability = pathfinderConfig.getTransportAvailability(banked);
				edgeAlternatives.addAll(Arrays.asList(availability.getTransportsAt(stepPoint)));
				edgeAlternatives.addAll(Arrays.asList(availability.getUsableTeleports()));
				edgeAlternatives.removeIf(t -> t.getDestination() != nextPoint);
			}

			// If at least one alternative requires no items, nothing to pick up for this edge.

			// If any alternative is fully satisfied by the player already, no pickup needed.
			if (edgeAlternatives.stream().anyMatch(t -> t.getItemRequirements() == null
				|| t.getItemRequirements().size() == 0 || eligibility.satisfiedByPlayer(t)))
			{
				continue;
			}

			// Collect the pickup maps of the alternatives the bank can fully
			// supply (display joins them by "or") and every bank item id any
			// plan touches — the plan's display ids are canonical (e.g. air
			// rune) while the bank may only hold a variant (e.g. mist rune).
			List<Map<Integer, Long>> supplyable = new ArrayList<>();
			for (Transport t : edgeAlternatives)
			{
				TransportEligibility.BankPickupPlan plan = eligibility.bankPickupPlan(t);
				if (plan.items != null && !plan.items.isEmpty() && seenPickups.add(plan.items))
				{
					supplyable.add(plan.items);
				}
				itemIds.addAll(plan.bankItemIds);
			}
			if (!supplyable.isEmpty())
			{
				groups.add(supplyable);
			}
		}

		if (targetItems != null)
		{
			TransportEligibility.BankPickupPlan targetPlan = eligibility.targetPickupPlan(targetItems);
			for (Map.Entry<Integer, Long> entry : targetPlan.items.entrySet())
			{
				groups.add(List.of(Map.of(entry.getKey(), entry.getValue())));
			}
			itemIds.addAll(targetPlan.bankItemIds);
		}

		return new BankPickupAnalysis(groups, itemIds);
	}
}
