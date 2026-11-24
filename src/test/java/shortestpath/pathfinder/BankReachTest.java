package shortestpath.pathfinder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.QuestState;
import net.runelite.api.Skill;
import net.runelite.api.gameval.DBTableID;
import net.runelite.api.gameval.InventoryID;
import org.junit.Test;
import shortestpath.TestShortestPathConfig;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.astar.*;
import shortestpath.requirement.PreferredBanks;
import shortestpath.settings.TeleportationItem;

/** Each bank's reach is its cheapest route from nowhere, which has to start with a teleport. */
public class BankReachTest
{
	@Test
	public void routesStartWithTheCheapestTeleport()
	{
		Map<String, BankReach.Reach> reach = reach(config(TeleportationItem.ALL));

		assertEquals("Ring of dueling", reach.get("Castle Wars").getTeleport());
		assertEquals("Crafting cape", reach.get("Crafting Guild").getTeleport());
		reach.forEach((name, bank) -> assertTrue(name + " starts with a teleport",
			bank == BankReach.BEYOND || bank.getTeleport() != null));
	}

	/** The one search settles each bank at the cost a search for that bank alone finds. */
	@Test
	public void matchesASearchPerBank()
	{
		for (TeleportationItem items : new TeleportationItem[] {TeleportationItem.NONE, TeleportationItem.ALL})
		{
			PathfinderConfig config = config(items);
			PreparedRoutingAccount account = config.prepareAStarRoutingAccount(true);
			Map<String, BankReach.Reach> reach = reach(config);
			RoutingStatic stat = TestWorldData.routingStatic();
			SiteGraph graph = new SiteGraph(stat, account);
			reach.forEach((name, bank) ->
			{
				int[] tiles = PreferredBanks.tiles(Set.of(name)).stream()
					.filter(tile -> stat.siteIndex(tile) >= 0 && account.bankAccessible(tile))
					.mapToInt(Integer::intValue).toArray();
				PreparedTarget target = PreparedTarget.prepare(graph, config.getMap(), tiles);
				AStarForwardSearch.Result alone = target.search(BankReach.NOWHERE, () -> false, 1,
					AStarPathfinder.restrictions(config, Set.of()), AStarForwardSearch.NO_PROGRESS,
					(tile, banked) -> true, StartOverlay.of(stat, config.getMap(), BankReach.NOWHERE));
				if (bank == BankReach.BEYOND)
					assertTrue(items + " " + name + " is beyond the limit", !alone.reached()
						|| alone.cost() > BankReach.LIMIT);
				else
					assertEquals(items + " " + name, alone.cost(), bank.getCost());
			});
		}
	}

	@Test
	public void noBankIsInTheWilderness()
	{
		PreferredBanks.tiles(Set.copyOf(PreferredBanks.NAMES)).forEach(tile ->
			assertFalse(WorldPointUtil.unpackWorldPoint(tile).toString(), WildernessChecker.isInWilderness(tile)));
	}

	@Test
	public void banksPastTheLimitAreBeyondIt()
	{
		assertTrue(reach(config(TeleportationItem.ALL)).get("Crafting Guild").getCost() <= BankReach.LIMIT);
		assertEquals("without its cape", BankReach.BEYOND, reach(config(TeleportationItem.NONE)).get("Crafting Guild"));
	}

	@Test
	public void cancelledReachNeverAnswers()
	{
		PathfinderConfig config = config(TeleportationItem.ALL);
		BankReach reach = new BankReach(config, config.prepareAStarRoutingAccount(true),
			TestWorldData::routingStatic);
		List<Map<String, BankReach.Reach>> answers = new ArrayList<>();
		reach.listen(answers::add);
		reach.cancel();
		reach.search();
		assertEquals(List.of(), answers);
	}

	private static Map<String, BankReach.Reach> reach(PathfinderConfig config)
	{
		BankReach reach = new BankReach(config, config.prepareAStarRoutingAccount(true),
			TestWorldData::routingStatic);
		List<Map<String, BankReach.Reach>> answers = new ArrayList<>();
		reach.listen(answers::add);
		reach.search();
		assertEquals("answers once the search ends", 1, answers.size());
		return answers.get(0);
	}

	/** Every quest and skill, no items held, and the given teleport items allowed. */
	public static TestPathfinderConfig config(TeleportationItem items)
	{
		Client client = mock(Client.class);
		TestShortestPathConfig settings = new TestShortestPathConfig();
		ItemContainer empty = mock(ItemContainer.class);
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		when(client.getClientThread()).thenReturn(Thread.currentThread());
		when(client.getDBTableRows(DBTableID.Quest.ID)).thenReturn(List.of());
		when(client.getBoostedSkillLevel(any(Skill.class))).thenReturn(99);
		doReturn(new Item[0]).when(empty).getItems();
		doReturn(empty).when(client).getItemContainer(InventoryID.INV);
		doReturn(empty).when(client).getItemContainer(InventoryID.WORN);
		settings.set("currencyThreshold", 10000000);
		settings.set("useTeleportationItems", items);
		TestPathfinderConfig config = new TestPathfinderConfig(client, settings, QuestState.FINISHED, true, true);
		config.refresh();
		return config;
	}
}
