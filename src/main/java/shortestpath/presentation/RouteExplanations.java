package shortestpath.presentation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.runelite.api.Quest;
import net.runelite.api.QuestState;
import net.runelite.api.Skill;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.ActiveSearch;
import shortestpath.pathfinder.AlternativeRoute;
import shortestpath.pathfinder.BankVisitState;
import shortestpath.pathfinder.PathStep;
import shortestpath.pathfinder.PathfinderConfig;
import shortestpath.pathfinder.ViaRoute;
import shortestpath.pathfinder.astar.ViaRoutes;
import shortestpath.requirement.RejectionReason;
import shortestpath.requirement.model.SkillLevels;
import shortestpath.transport.Transport;

/**
 * The answer to "why didn't the route use this?", in the player's words. Every answer is one of:
 * it is already used; it can't be used (and what would change that); taking it is slower; or it
 * is faster but the player's own settings add more than it saves.
 */
public final class RouteExplanations
{
	/** How near a target a journey leaving it counts as leaving the target. */
	private static final int AT_TARGET = 10;

	private RouteExplanations()
	{
	}

	/**
	 * The answer that needs no search, when there is one: the choice is already on the route, or
	 * none of its transports can be used. Otherwise null, with the usable ones added to {@code usable}.
	 */
	public static String immediate(ActiveSearch search, PathfinderConfig config, WhyNotCandidates.Choice choice,
		List<Transport> usable)
	{
		for (Transport transport : choice.getTransports())
			if (onRoute(search, transport)) return choice.getName() + " is already on your route.";
		String reason = null;
		for (Transport transport : choice.getTransports())
		{
			String unavailable = unavailable(config, transport);
			if (unavailable == null) usable.add(transport);
			else if (reason == null) reason = unavailable;
		}
		return usable.isEmpty() ? choice.getName() + " isn't used: " + reason + "." : null;
	}

	/** Whether to offer {@code choice}: not journeys leaving the target, which no route would take. */
	public static boolean worthAsking(ActiveSearch search, WhyNotCandidates.Choice choice)
	{
		if (!choice.isLeaving()) return true;
		for (Transport transport : choice.getTransports())
			for (int target : search.getTargets().points())
				if (WorldPointUtil.distanceBetween2D(transport.getOrigin(), target) <= AT_TARGET)
					return false;
		return true;
	}

	/** Whether the search's own route already takes {@code transport}. */
	public static boolean onRoute(ActiveSearch search, Transport transport)
	{
		for (PathStep step : search.getRoutePath(0))
		{
			if (ViaRoutes.same(step.getTransport(), transport)) return true;
		}
		return false;
	}

	/**
	 * Whether "why not?" should offer {@code transport}: not when it is for another kind of world
	 * (seasonal, Deadman), which no account here could change.
	 */
	public static boolean offered(PathfinderConfig config, Transport transport)
	{
		RejectionReason reason = config.rejectionReason(transport);
		return reason != RejectionReason.SEASONAL_WORLD && reason != RejectionReason.DEADMAN_ITEM;
	}

	/** Why the player can't take {@code transport} at all, or null when the route search may take it. */
	public static String unavailable(PathfinderConfig config, Transport transport)
	{
		RejectionReason reason = config.rejectionReason(transport);
		if (reason != RejectionReason.NONE) return reason(config, transport, reason);
		if (config.holdsItemsFor(transport, BankVisitState.CARRIED)
			|| config.holdsItemsFor(transport, BankVisitState.BANKED)) return null;
		return "you don't have the items it needs, carried or in the bank";
	}

	/** The chat line for a finished "why not?" query. */
	public static String answer(ActiveSearch search, PathfinderConfig config, String name, List<Transport> transports,
		ViaRoute via)
	{
		switch (via.getOutcome())
		{
			case UNUSABLE:
				// The requirements passed, yet the search was not offered it: its items are only in
				// the bank while the route may not bank, or a wilderness limit.
				for (Transport transport : transports)
					if (config.holdsItemsFor(transport, BankVisitState.CARRIED))
						return name + " can't be used from here with your current settings.";
				return name + " needs items from your bank, and Include Path To Bank is off.";
			case NO_ROUTE_TO_IT:
				return "No route from where you are reaches " + name + ".";
			case NO_ROUTE_FROM_IT:
				return "No route from where " + name + " lands reaches your target.";
			case CANCELLED:
				return "Ran out of time looking for a route via " + name + ".";
			default:
				break;
		}
		AlternativeRoute route = via.getRoute();
		int fastest = route.getPathCost() - route.getExtraCost();
		int viaPenalty = penalties(config, route.getPathSteps(), null);
		int fastestPenalty = penalties(config, search.getRoutePath(0), null);
		int viaTicks = route.getPathCost() - viaPenalty, fastestTicks = fastest - fastestPenalty;
		String shown = shownAs(via);
		int slower = viaTicks - fastestTicks, added = viaPenalty - fastestPenalty;
		String time = slower < 0 ? ticks(-slower) + " faster" : slower == 0 ? "just as fast" : ticks(slower) + " slower";
		if (added > 0)
		{
			Map<String, Integer> sources = new LinkedHashMap<>();
			penalties(config, route.getPathSteps(), sources);
			return "Via " + name + " is " + time + (slower < 0 ? ", but" : ", and") + " your settings add " + added
				+ " more to it (" + list(sources) + ")." + shown;
		}
		if (slower == 0) return "Via " + name + " takes the same time, " + ticks(viaTicks) + "." + shown;
		return "Via " + name + " is " + time + ": " + viaTicks + " against " + fastestTicks + "." + shown;
	}

	/**
	 * What the player's settings add to the transports along {@code path}, on top of their time:
	 * the per-type, consumable and per-item thresholds. Fills {@code added} with
	 * each transport's share when given.
	 */
	static int penalties(PathfinderConfig config, List<PathStep> path, Map<String, Integer> added)
	{
		int total = 0;
		for (PathStep step : path)
		{
			Transport transport = step.getTransport();
			if (transport == null) continue;
			int cost = config.getAdditionalTransportCost(transport);
			if (cost <= 0) continue;
			total += cost;
			if (added != null) added.merge(RouteChoices.label(transport), cost, Integer::sum);
		}
		return total;
	}

	private static String list(Map<String, Integer> added)
	{
		List<String> parts = new ArrayList<>();
		added.forEach((label, cost) -> parts.add(label + " +" + cost));
		return String.join(", ", parts);
	}

	/** " Showing it as route 2." once a found route has been shown; empty for a preview. */
	public static String shownAs(ViaRoute via)
	{
		return via.getRouteNumber() < 0 ? "" : " Showing it as route " + (via.getRouteNumber() + 1) + ".";
	}

	private static String ticks(int ticks)
	{
		return ticks == 1 ? "1 tick" : ticks + " ticks";
	}

	private static String reason(PathfinderConfig config, Transport transport, RejectionReason reason)
	{
		switch (reason)
		{
			case SAILING:
				return "teleports aren't used while you're sailing";
			case POH_DISABLED:
				return "house transports are turned off in the settings";
			case LEAGUE_REGION:
				return "it's in a league area you haven't unlocked";
			case TYPE_DISABLED:
				return "its transport type is turned off in the settings";
			case POH_VARIANT:
				return "that house version is turned off in the settings";
			case SEASONAL_WORLD:
				return "it only works on seasonal worlds";
			case DEADMAN_ITEM:
				return "it needs a Deadman mode item";
			case BLOCKED_ITEM:
				return "you've restricted the item it needs";
			case TELEPORT_MODE:
				return "the Teleportation items setting leaves it out";
			case RESPAWN_DECLARED:
				return "you haven't set that respawn point in the settings";
			case UNLOCK_GATE:
				return "it needs an unlock you haven't set in the settings";
			case JEWELLERY_BOX_TIER:
				return "your jewellery box setting doesn't include it";
			case SKILL_LEVEL:
				return "it needs " + skills(transport);
			case QUEST:
				return "it needs " + quests(config, transport);
			case PLANTED_SPIRIT_TREE:
				return "you can't use that planted spirit tree";
			case ITEM_REQUIREMENT:
				return "you don't have the items it needs, carried or in the bank";
			case VARBIT:
			case VARPLAYER:
			default:
				return "you haven't unlocked it yet";
		}
	}

	private static String skills(Transport transport)
	{
		List<String> parts = new ArrayList<>();
		Skill[] skills = Skill.values();
		for (int i = 0; i < skills.length; i++)
		{
			int level = transport.getSkillLevels().get(i);
			if (level > 1) parts.add(level + " " + skills[i].getName());
		}
		int total = transport.getSkillLevels().totalLevel();
		if (total > 0) parts.add(total + " total level");
		int questPoints = transport.getSkillLevels().get(SkillLevels.QUEST_POINTS_INDEX);
		if (questPoints > 0) parts.add(questPoints + " quest points");
		return parts.isEmpty() ? "higher levels" : String.join(", ", parts);
	}

	private static String quests(PathfinderConfig config, Transport transport)
	{
		List<String> parts = new ArrayList<>();
		for (Quest quest : transport.getQuests())
			if (!QuestState.FINISHED.equals(config.getQuestState(quest))) parts.add(quest.getName());
		return parts.isEmpty() ? "a quest" : String.join(", ", parts);
	}
}
