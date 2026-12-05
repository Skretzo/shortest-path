package shortestpath.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.ActiveSearch;
import shortestpath.pathfinder.AlternativeRoute;
import shortestpath.pathfinder.BankVisitState;
import shortestpath.pathfinder.PathStep;
import shortestpath.pathfinder.PathfinderConfig;
import shortestpath.pathfinder.PathfinderResult;
import shortestpath.pathfinder.ViaRoute;
import shortestpath.pathfinder.astar.ViaRoutes;
import shortestpath.presentation.PathAnnotator;
import shortestpath.presentation.WhyNotCandidates;
import shortestpath.requirement.RejectionReason;
import shortestpath.scheduler.PathScheduler;
import shortestpath.transport.Transport;
import shortestpath.transport.TransportType;
import shortestpath.widgets.WidgetGeometry;

public class WhyNotQueriesTest
{
	private static final int START = WorldPointUtil.packWorldPoint(3200, 3200, 0);
	private static final int LANDING = WorldPointUtil.packWorldPoint(2757, 3478, 0);

	private Client client;
	private PathScheduler scheduler;
	private PathfinderConfig config;
	private ActiveSearch search;
	private WhyNotQueries queries;
	private final Transport tablet = new Transport.TransportBuilder().destination(LANDING)
		.type(TransportType.TELEPORTATION_ITEM).displayInfo("Camelot tablet").duration(4).build();
	private final WhyNotCandidates.Choice choice = new WhyNotCandidates.Choice("Camelot tablet", List.of(tablet), 0,
		false);

	@Before
	public void setUp()
	{
		client = mock(Client.class);
		scheduler = mock(PathScheduler.class);
		config = mock(PathfinderConfig.class);
		PathAnnotator annotator = mock(PathAnnotator.class);
		when(annotator.getPathfinderConfig()).thenReturn(config);
		when(config.rejectionReason(any())).thenReturn(RejectionReason.NONE);
		when(config.holdsItemsFor(any(), eq(BankVisitState.BANKED))).thenReturn(true);
		search = routed(List.of(new PathStep(START, BankVisitState.CARRIED), new PathStep(LANDING, BankVisitState.CARRIED)), 5);
		when(scheduler.getActiveSearch()).thenReturn(search);
		queries = new WhyNotQueries(client, scheduler, annotator, mock(WidgetGeometry.class));
	}

	@Test
	public void aHoveredAnswerIsKeptAndItsRouteShownWithoutSearchingAgain()
	{
		queries.preview(choice);
		assertTrue(queries.isPending(choice));
		answerPreview(found(15, 10));

		assertEquals("Via Camelot tablet is 10 ticks slower: 15 against 5.", queries.answer(choice).getText());
		// Hovering again doesn't search again.
		queries.preview(choice);
		verify(scheduler).previewVia(any(), any(), any());

		queries.ask(choice);
		ArgumentCaptor<BiConsumer<ActiveSearch, ViaRoute>> shown = callback();
		verify(scheduler).showVia(any(), shown.capture());
		verify(scheduler, never()).findVia(any(), any());
		shown.getValue().accept(search, new ViaRoute(ViaRoutes.Outcome.FOUND, null, 1));
		verify(client).addChatMessage(ChatMessageType.GAMEMESSAGE, "",
			"Via Camelot tablet is 10 ticks slower: 15 against 5. Showing it as route 2.", null);
	}

	@Test
	public void anAbandonedPreviewIsNotKept()
	{
		queries.preview(choice);
		ArgumentCaptor<BooleanSupplier> stale = ArgumentCaptor.forClass(BooleanSupplier.class);
		ArgumentCaptor<BiConsumer<ActiveSearch, ViaRoute>> done = callback();
		verify(scheduler).previewVia(any(), stale.capture(), done.capture());
		queries.hoverCleared();
		assertTrue(stale.getValue().getAsBoolean());
		done.getValue().accept(search, new ViaRoute(ViaRoutes.Outcome.CANCELLED, null, -1));

		assertNull(queries.answer(choice));
		// Back on it: asked again.
		queries.preview(choice);
		verify(scheduler, org.mockito.Mockito.times(2)).previewVia(any(), any(), any());
	}

	@Test
	public void aTransportOnTheRouteIsAnsweredAtOnce()
	{
		ActiveSearch onRoute = routed(List.of(new PathStep(START, BankVisitState.CARRIED),
			new PathStep(LANDING, BankVisitState.CARRIED, tablet)), 5);
		when(scheduler.getActiveSearch()).thenReturn(onRoute);

		queries.preview(choice);

		assertEquals("Camelot tablet is already on your route.", queries.answer(choice).getText());
		verify(scheduler, never()).previewVia(any(), any(), any());
	}

	@Test
	public void aNewRouteForgetsTheAnswers()
	{
		queries.preview(choice);
		answerPreview(found(15, 10));
		ActiveSearch next = routed(List.of(new PathStep(START, BankVisitState.CARRIED)), 5);
		when(scheduler.getActiveSearch()).thenReturn(next);

		assertNull(queries.answer(choice));
	}

	private void answerPreview(ViaRoute via)
	{
		ArgumentCaptor<BiConsumer<ActiveSearch, ViaRoute>> done = callback();
		verify(scheduler).previewVia(any(), any(), done.capture());
		done.getValue().accept(search, via);
	}

	@SuppressWarnings("unchecked")
	private static ArgumentCaptor<BiConsumer<ActiveSearch, ViaRoute>> callback()
	{
		return ArgumentCaptor.forClass((Class<BiConsumer<ActiveSearch, ViaRoute>>) (Class<?>) BiConsumer.class);
	}

	private ViaRoute found(int cost, int extra)
	{
		List<PathStep> steps = List.of(new PathStep(START, BankVisitState.CARRIED),
			new PathStep(LANDING, BankVisitState.BANKED, tablet));
		PathfinderResult result = mock(PathfinderResult.class);
		when(result.getPathSteps()).thenReturn(steps);
		when(result.getPathCost()).thenReturn(cost);
		return new ViaRoute(ViaRoutes.Outcome.FOUND, new AlternativeRoute(result, List.of(), 0, extra, 0, tablet), -1);
	}

	private static ActiveSearch routed(List<PathStep> path, int cost)
	{
		ActiveSearch search = mock(ActiveSearch.class);
		PathfinderResult result = mock(PathfinderResult.class);
		when(result.isReached()).thenReturn(true);
		when(result.getPathCost()).thenReturn(cost);
		when(search.isDone()).thenReturn(true);
		when(search.getResult()).thenReturn(result);
		when(search.getRoutePath(0)).thenReturn(new ArrayList<>(path));
		return search;
	}
}
