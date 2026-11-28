"""公開行政区域データを都道府県単位で結合し、Run向けの描画データにする。"""
import json
import math
import sys
from pathlib import Path

from shapely.geometry import shape, Polygon, MultiPolygon, Point
from shapely.ops import unary_union, transform


def spherical_area(ring):
    """球面上の輪郭面積を平方キロメートルで概算する。"""
    pairs = list(ring.coords)
    return abs(sum(math.radians(b[0] - a[0]) *
                   (2 + math.sin(math.radians(a[1])) + math.sin(math.radians(b[1])))
                   for a, b in zip(pairs, pairs[1:]))) * 6371.0088 ** 2 / 2


def project(x, y, z=None):
    return (x - 128) * math.cos(math.radians(36)) * 63 + 35, (46 - y) * 63 + 20


def main():
    source, destination = map(Path, sys.argv[1:3])
    data = json.loads(source.read_text(encoding="utf-8"))
    grouped = {}
    names = {}
    for feature in data["features"]:
        if not feature.get("geometry"):
            continue
        code = int(feature["properties"]["N03_007"][:2])
        names[code] = feature["properties"]["N03_001"]
        geometry = shape(feature["geometry"])
        grouped.setdefault(code, []).append(geometry if geometry.is_valid else geometry.buffer(0))
    output = []
    for code in sorted(grouped):
        merged = unary_union(grouped[code])
        polygons = list(merged.geoms) if isinstance(merged, MultiPolygon) else [merged]
        area = sum(spherical_area(p.exterior) - sum(spherical_area(r) for r in p.interiors)
                   for p in polygons if isinstance(p, Polygon))
        visible = []
        for polygon in polygons:
            if not isinstance(polygon, Polygon) or polygon.area < 0.00006:
                continue
            # 沖縄を左上の空き海域へ移し、離島で本土が小さくなりすぎないようにする。
            if code == 47:
                polygon = transform(lambda x, y, z=None: (132 + (x - 127) * .7, 39 + (y - 26) * .7), polygon)
            elif polygon.centroid.y < 30 or polygon.centroid.x > 146.5:
                continue
            visible.append(transform(project, polygon.simplify(.009, preserve_topology=True)))
        combined = unary_union(visible)
        largest = max(visible, key=lambda p: p.area)
        center = largest.representative_point()
        min_x, min_y, max_x, max_y = combined.bounds
        radii = []
        # 等間隔の内部標本で、円の半径と県内の着色面積比の対応を生成する。
        for x_index in range(90):
            for y_index in range(90):
                point = Point(min_x + (x_index + .5) / 90 * (max_x - min_x),
                              min_y + (y_index + .5) / 90 * (max_y - min_y))
                if combined.contains(point):
                    radii.append(point.distance(center))
        radii.sort()
        maximum = max(Point(x, y).distance(center) for p in visible for x, y in p.exterior.coords)
        levels = [0] + [round(radii[min(len(radii) - 1, int(len(radii) * n / 100))], 3)
                        for n in range(1, 100)] + [round(maximum + 1, 3)]
        rings = []
        for polygon in visible:
            for ring in [polygon.exterior, *polygon.interiors]:
                rings.append([[round(x, 2), round(y, 2)] for x, y in ring.coords])
        output.append(dict(id=code, name=names[code], area=round(area, 3), rings=rings,
                           center=[round(center.x, 2), round(center.y, 2)], radii=levels))
    assert len(output) == 47
    destination.parent.mkdir(parents=True, exist_ok=True)
    destination.write_text(json.dumps(output, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
    print(f"{len(output)}都道府県 / {destination.stat().st_size} bytes")


if __name__ == "__main__":
    main()
