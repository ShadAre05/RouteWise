from math import sin

from app.services.route_line import MAX_POINTS, simplify


def wavy_line(n: int) -> list[tuple[float, float]]:
    """A line from Vilnius to Warsaw with a small wobble, like the answer of the routing engine."""
    return [(25.28 - 4.27 * i / (n - 1), 54.69 - 2.46 * i / (n - 1) + 0.3 * sin(i / n * 12)) for i in range(n)]


def test_a_short_line_is_only_rounded():
    line = [(25.2800049, 54.6900049), (21.01, 52.23)]
    assert simplify(line) == [(25.28, 54.69), (21.01, 52.23)]


def test_a_long_line_is_reduced_and_keeps_its_ends():
    line = wavy_line(20000)
    reduced = simplify(line)
    assert len(reduced) <= MAX_POINTS
    assert reduced[0] == (round(line[0][0], 5), round(line[0][1], 5))
    assert reduced[-1] == (round(line[-1][0], 5), round(line[-1][1], 5))


def test_the_reduced_line_stays_close_to_the_original_and_keeps_a_corner():
    # a right angle in the middle: it must survive the reduction
    line = [(20.0 + i * 0.001, 50.0) for i in range(3000)] + [(23.0, 50.0 + i * 0.001) for i in range(1, 3000)]
    reduced = simplify(line, max_points=50)
    assert len(reduced) <= 50
    assert any(abs(lon - 22.999) < 0.01 and abs(lat - 50.0) < 0.01 for lon, lat in reduced)


def test_the_answer_has_the_exact_line_and_the_history_a_coarse_one():
    import uuid

    from tests.unit.test_services import add_vehicle, make_trip_service, request

    service, vehicles = make_trip_service()
    uid = uuid.uuid4()
    add_vehicle(vehicles, uid)
    trip = service.calculate_and_save(uid, request())
    assert trip.route_line == [(25.28, 54.69), (21.01, 52.23)]
    stored = service.get(trip.id).route_line  # the first and the last 2 km are cut off, the rest is rounded
    assert len(stored) == 2 and stored[0] != trip.route_line[0] and stored[1] != trip.route_line[-1]
    assert service.list(uid, 10, 0)[0][0].route_line == []
