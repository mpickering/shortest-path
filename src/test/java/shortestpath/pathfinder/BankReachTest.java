package shortestpath.pathfinder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
		reach.forEach((name, bank) -> assertNotNull(name + " starts with a teleport", bank.getTeleport()));
	}

	@Test
	public void fewerTeleportsCostMore()
	{
		Map<String, BankReach.Reach> all = reach(config(TeleportationItem.ALL));
		Map<String, BankReach.Reach> none = reach(config(TeleportationItem.NONE));

		assertTrue(none.get("Castle Wars").getCost() >= all.get("Castle Wars").getCost());
		assertTrue("the Crafting Guild needs its cape", !none.containsKey("Crafting Guild")
			|| none.get("Crafting Guild").getCost() > all.get("Crafting Guild").getCost());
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
		PreferredBanks.NAMES.forEach(reach::search);
		assertEquals(List.of(), answers);
	}

	private static Map<String, BankReach.Reach> reach(PathfinderConfig config)
	{
		BankReach reach = new BankReach(config, config.prepareAStarRoutingAccount(true),
			TestWorldData::routingStatic);
		List<Map<String, BankReach.Reach>> answers = new ArrayList<>();
		reach.listen(answers::add);
		PreferredBanks.NAMES.forEach(reach::search);
		assertEquals("answers once every bank is searched", 1, answers.size());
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
