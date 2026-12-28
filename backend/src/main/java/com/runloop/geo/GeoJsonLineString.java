package com.runloop.geo;

import java.util.ArrayList;
import java.util.List;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.LineString;

/**
 * A GeoJSON LineString geometry: {"type":"LineString","coordinates":[[lon, lat], ...]}.
 * Shared by run and route, so neither package depends on the other for its JSON.
 */
public record GeoJsonLineString(String type, List<double[]> coordinates) {

	public static GeoJsonLineString from(LineString route) {
		List<double[]> positions = new ArrayList<>();
		for (Coordinate c : route.getCoordinates()) {
			positions.add(new double[] { c.x, c.y });
		}
		return new GeoJsonLineString("LineString", positions);
	}
}
