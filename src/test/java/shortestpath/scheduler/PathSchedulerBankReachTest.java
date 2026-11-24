package shortestpath.scheduler;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import net.runelite.api.Client;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.ui.overlay.worldmap.WorldMapPointManager;
import shortestpath.TestShortestPathConfig;
import shortestpath.pathfinder.BankReach;
import shortestpath.pathfinder.BankReachTest;
import shortestpath.pathfinder.TestWorldData;
import shortestpath.sailing.SailingService;
import shortestpath.settings.Settings;
import shortestpath.settings.TeleportationItem;

/** The banks are searched once per set of teleports, however often the Banks section opens. */
public class PathSchedulerBankReachTest
{
	private PathScheduler scheduler;

	@Before
	public void setUp() throws ReflectiveOperationException
	{
		ClientThread clientThread = mock(ClientThread.class);
		doAnswer(call ->
		{
			((Runnable) call.getArgument(0)).run();
			return null;
		}).when(clientThread).invokeLater(org.mockito.ArgumentMatchers.any(Runnable.class));
		scheduler = new PathScheduler(mock(Client.class), clientThread,
			Settings.wrap(new TestShortestPathConfig()), mock(WorldMapPointManager.class), new DebugState());
		Field field = PathScheduler.class.getDeclaredField("aStarRoutingStatic");
		field.setAccessible(true);
		field.set(scheduler, TestWorldData.routingStaticProvider());
	}

	@After
	public void tearDown()
	{
		scheduler.shutdown();
	}

	@Test
	public void banksAreSearchedAgainOnlyWhenTheTeleportsChange() throws Exception
	{
		scheduler.attach(BankReachTest.config(TeleportationItem.ALL), mock(SailingService.class), null);
		Map<String, BankReach.Reach> first = request().get(30, TimeUnit.SECONDS);

		CompletableFuture<Map<String, BankReach.Reach>> again = request();
		assertEquals("unchanged teleports answer at once", first, again.getNow(null));

		scheduler.attach(BankReachTest.config(TeleportationItem.NONE), mock(SailingService.class), null);
		CompletableFuture<Map<String, BankReach.Reach>> changed = request();
		assertFalse("other teleports search again", changed.isDone());
		assertNotEquals(first, changed.get(30, TimeUnit.SECONDS));
	}

	private CompletableFuture<Map<String, BankReach.Reach>> request()
	{
		CompletableFuture<Map<String, BankReach.Reach>> reach = new CompletableFuture<>();
		scheduler.requestBankReach(reach::complete);
		return reach;
	}
}
