package shortestpath.overlay;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.awt.Rectangle;
import net.runelite.api.Client;
import net.runelite.api.Point;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.worldmap.WorldMap;
import org.junit.Test;
import shortestpath.WorldPointUtil;
import shortestpath.widgets.WidgetGeometry;

public class WorldMapCanvasTest
{
	@Test
	public void undergroundMarkersAndHoverUseDrawnCoordinates()
	{
		Client client = mock(Client.class);
		Widget map = mock(Widget.class);
		Widget mapList = mock(Widget.class);
		Widget mapName = mock(Widget.class);
		WorldMap worldMap = mock(WorldMap.class);
		when(client.getWorldMap()).thenReturn(worldMap);
		when(worldMap.getWorldMapZoom()).thenReturn(8f);
		when(worldMap.getWorldMapPosition()).thenReturn(new Point(1310, 9997));
		when(client.getWidget(InterfaceID.Worldmap.MAP_CONTAINER)).thenReturn(map);
		when(map.getBounds()).thenReturn(new Rectangle(0, 0, 512, 352));
		when(client.getWidget(InterfaceID.Worldmap.MAPLIST_DISPLAY)).thenReturn(mapList);
		when(mapList.getDynamicChildren()).thenReturn(new Widget[]{mapName});
		when(mapName.getText()).thenReturn("Kourend Underground");
		WidgetGeometry geometry = new WidgetGeometry(client, null);
		WorldMapCanvas canvas = new WorldMapCanvas(client, geometry);
		int real = WorldPointUtil.packWorldPoint(1438, 10093, 1);
		int drawn = WorldPointUtil.packWorldPoint(1310, 9997, 1);
		int x = geometry.mapWorldPointToGraphicsPointX(drawn);
		int y = geometry.mapWorldPointToGraphicsPointY(drawn);

		assertEquals(x, canvas.x(real));
		assertEquals(y, canvas.y(real));
		assertEquals(new Rectangle(x - 4, y - 4, 8, 8), canvas.tileRect(real));
		assertTrue(canvas.isHovered(real, new Point(x, y)));
		assertFalse(canvas.isHovered(real, new Point(x + 9, y)));
	}
}
