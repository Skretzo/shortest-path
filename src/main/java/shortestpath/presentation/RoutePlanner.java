package shortestpath.presentation;

import java.util.*;
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.RequiredArgsConstructor;
import shortestpath.pathfinder.ActiveSearch;
import shortestpath.pathfinder.BankVisitState;
import shortestpath.pathfinder.PathStep;
import shortestpath.pathfinder.sailing.SailingMooring;
import shortestpath.pathfinder.sailing.SailingMoorings;
import shortestpath.requirement.TransportEligibility;
import shortestpath.requirement.model.ItemRequirement;
import shortestpath.requirement.model.TransportItems;
import shortestpath.transport.Transport;
import shortestpath.transport.TransportType;

/**
 * Builds the {@link RoutePlan} of the displayed route and keeps it until the route or the player's
 * items change. Called from the overlays on the client thread.
 */
@Singleton
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class RoutePlanner
{
	private final PathAnnotator annotator;

	// The plan is rebuilt when any of these change. Each search publishes a new immutable path.
	private ActiveSearch planSearch;
	private List<PathStep> planPath;
	private boolean planDone;
	private boolean planHasResult;
	private int planRevision = -1;
	private RoutePlan plan = RoutePlan.EMPTY;

	/** The plan of {@code search}'s current path; {@link RoutePlan#EMPTY} when there is none. */
	public RoutePlan planFor(ActiveSearch search)
	{
		List<PathStep> path = search == null ? null : search.getPath();
		if (path == null || path.isEmpty())
		{
			return RoutePlan.EMPTY;
		}
		boolean done = search.isDone();
		boolean hasResult = search.getResult() != null;
		int revision = annotator.itemStateRevision();
		if (search != planSearch || path != planPath || done != planDone || hasResult != planHasResult
			|| revision != planRevision)
		{
			planSearch = search;
			planPath = path;
			planDone = done;
			planHasResult = hasResult;
			planRevision = revision;
			// A route still being searched is only drawn; it is labelled once it settles
			plan = done ? build(search, path) : new RoutePlan(path, List.of(), null, Set.of(), -1);
		}
		return plan;
	}

	private RoutePlan build(ActiveSearch search, List<PathStep> path)
	{
		TransportEligibility eligibility = annotator.getPathfinderConfig().getEligibility();
		List<RoutePlan.Hint> hints = new ArrayList<>();
		Set<Integer> fairyRingItemIds = new HashSet<>();
		int lastFairyRingIndex = -1;
		for (int i = 0; i + 1 < path.size(); i++)
		{
			PathStep current = path.get(i);
			// Within a stretch at sea no transport is taken
			PathStep next = PathStep.sailedInto(path, i + 1) ? null : annotator.nextPathStep(path, i);
			Set<Transport> transports = next == null ? Set.of() : annotator.transportsForEdge(current, next);
			int labelTile = current.getPackedPosition();
			List<String> usableLabels = new ArrayList<>();
			List<String> otherLabels = new ArrayList<>();
			for (Transport transport : transports)
			{
				if (TransportType.FAIRY_RING.equals(transport.getType()))
				{
					lastFairyRingIndex = i;
					addRequirementIds(transport.getItemRequirements(), fairyRingItemIds);
				}
				// Boarding a boat: label it at its berth, not the land tile nor the first tile at sea
				if (transport.getType() == TransportType.SAILING && !current.isSailing() && path.get(i + 1).isSailing())
				{
					SailingMooring mooring = SailingMoorings.atLand(labelTile);
					labelTile = mooring != null ? mooring.berthTile() : path.get(i + 1).getPackedPosition();
				}
				String text = annotator.formatTransportDisplay(transport);
				if (text == null || text.isEmpty())
				{
					continue;
				}
				// A transport into the house names how the route leaves it
				String exit = annotator.getPohExitInfo(next.getPackedPosition(), path, i);
				String label = exit == null ? text : text + " (Exit: " + exit + ")";
				if (eligibility == null || eligibility.satisfiedByPlayer(transport))
				{
					usableLabels.add(label);
				}
				else
				{
					otherLabels.add(label);
				}
			}
			if (!transports.isEmpty())
			{
				// Label the transports the player can use, or all of them when none are usable
				hints.add(new RoutePlan.Hint(i, labelTile, transports, usableLabels.isEmpty() ? otherLabels : usableLabels));
			}
		}

		RoutePlan.BankStop bankStop = null;
		int bankIndex = bankStopIndex(path);
		if (bankIndex >= 0)
		{
			BankPickupRequirements.BankPickupResult pickup = annotator.getBankPickup(path, bankIndex, search);
			bankStop = new RoutePlan.BankStop(bankIndex, path.get(bankIndex).getPackedPosition(),
				pickup == null ? List.of() : pickup.phrases, pickup == null ? Set.of() : pickup.bankItemIds);
		}
		return new RoutePlan(path, hints, bankStop, fairyRingItemIds, lastFairyRingIndex);
	}

	/**
	 * The step where the route switches to banked items: the step before the switch, which stands on
	 * the bank tile, or 0 when the route starts banked. -1 when it never banks.
	 */
	private static int bankStopIndex(List<PathStep> path)
	{
		if (path.get(0).getBankVisitState() == BankVisitState.BANKED)
		{
			return 0;
		}
		for (int i = 0; i + 1 < path.size(); i++)
		{
			if (path.get(i).getBankVisitState() == BankVisitState.CARRIED
				&& path.get(i + 1).getBankVisitState() == BankVisitState.BANKED)
			{
				return i;
			}
		}
		return -1;
	}

	/** Adds every item, staff and offhand id of {@code items} to {@code target}. */
	public static void addRequirementIds(TransportItems items, Set<Integer> target)
	{
		if (items == null)
		{
			return;
		}
		for (ItemRequirement req : items.getRequirements())
		{
			addIds(req.getItemIds(), target);
			addIds(req.getStaffIds(), target);
			addIds(req.getOffhandIds(), target);
		}
	}

	private static void addIds(int[] ids, Set<Integer> target)
	{
		if (ids == null)
		{
			return;
		}
		for (int id : ids)
		{
			if (id >= 0)
			{
				target.add(id);
			}
		}
	}
}
