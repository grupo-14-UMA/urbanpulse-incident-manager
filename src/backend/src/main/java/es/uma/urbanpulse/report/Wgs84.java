package es.uma.urbanpulse.report;

import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.geom.PrecisionModel;

/** Builds points in WGS 84 (SRID 4326), the reference system of every location. */
final class Wgs84 {

	private static final GeometryFactory FACTORY = new GeometryFactory(new PrecisionModel(), 4326);

	private Wgs84() {
	}

	static Point point(double longitude, double latitude) {
		return FACTORY.createPoint(new Coordinate(longitude, latitude));
	}

}
