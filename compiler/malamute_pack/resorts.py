"""Resort definitions and pack size budgets."""

from dataclasses import dataclass


@dataclass(frozen=True)
class ResortConfig:
    resort_id: str
    name: str
    bbox: tuple[float, float, float, float]  # (min_lon, min_lat, max_lon, max_lat)
    grading_system: str  # "NA" | "EU"
    max_pack_bytes: int


RESORTS: dict[str, ResortConfig] = {
    "mammoth": ResortConfig(
        resort_id="mammoth",
        name="Mammoth Mountain",
        bbox=(-119.070, 37.610, -118.990, 37.665),
        grading_system="NA",
        max_pack_bytes=8 * 1024 * 1024,
    ),
    "palisades": ResortConfig(
        resort_id="palisades",
        name="Palisades Tahoe",
        bbox=(-120.295, 39.155, -120.215, 39.210),
        grading_system="NA",
        max_pack_bytes=8 * 1024 * 1024,
    ),
    "whistler": ResortConfig(
        resort_id="whistler",
        name="Whistler Blackcomb",
        bbox=(-123.005, 50.045, -122.875, 50.130),
        grading_system="NA",
        max_pack_bytes=12 * 1024 * 1024,
    ),
    # Major Lake Tahoe Resorts
    "heavenly": ResortConfig(
        resort_id="heavenly",
        name="Heavenly Mountain Resort",
        bbox=(-119.946, 38.911, -119.878, 38.970),
        grading_system="NA",
        max_pack_bytes=8 * 1024 * 1024,
    ),
    "northstar": ResortConfig(
        resort_id="northstar",
        name="Northstar California",
        bbox=(-120.172, 39.235, -120.115, 39.281),
        grading_system="NA",
        max_pack_bytes=8 * 1024 * 1024,
    ),
    "kirkwood": ResortConfig(
        resort_id="kirkwood",
        name="Kirkwood Mountain Resort",
        bbox=(-120.091, 38.655, -120.041, 38.696),
        grading_system="NA",
        max_pack_bytes=8 * 1024 * 1024,
    ),
    "sugar_bowl": ResortConfig(
        resort_id="sugar_bowl",
        name="Sugar Bowl Resort",
        bbox=(-120.357, 39.285, -120.314, 39.316),
        grading_system="NA",
        max_pack_bytes=8 * 1024 * 1024,
    ),
    "sierra_at_tahoe": ResortConfig(
        resort_id="sierra_at_tahoe",
        name="Sierra-at-Tahoe",
        bbox=(-120.103, 38.785, -120.049, 38.807),
        grading_system="NA",
        max_pack_bytes=8 * 1024 * 1024,
    ),
    "mt_rose": ResortConfig(
        resort_id="mt_rose",
        name="Mt. Rose Ski Tahoe",
        bbox=(-119.898, 39.308, -119.868, 39.3302),
        grading_system="NA",
        max_pack_bytes=8 * 1024 * 1024,
    ),
    # Seattle-Area & Cascade Resorts
    "crystal_mountain": ResortConfig(
        resort_id="crystal_mountain",
        name="Crystal Mountain",
        bbox=(-121.511, 46.907, -121.465, 46.965),
        grading_system="NA",
        max_pack_bytes=8 * 1024 * 1024,
    ),
    "snoqualmie": ResortConfig(
        resort_id="snoqualmie",
        name="The Summit at Snoqualmie",
        bbox=(-121.431, 47.379, -121.393, 47.428),
        grading_system="NA",
        max_pack_bytes=8 * 1024 * 1024,
    ),
    "alpental": ResortConfig(
        resort_id="alpental",
        name="Alpental",
        bbox=(-121.464, 47.432, -121.416, 47.460),
        grading_system="NA",
        max_pack_bytes=8 * 1024 * 1024,
    ),
    "stevens_pass": ResortConfig(
        resort_id="stevens_pass",
        name="Stevens Pass",
        bbox=(-121.113, 47.723, -121.065, 47.748),
        grading_system="NA",
        max_pack_bytes=8 * 1024 * 1024,
    ),
    "mt_baker": ResortConfig(
        resort_id="mt_baker",
        name="Mt. Baker Ski Area",
        bbox=(-121.688, 48.844, -121.644, 48.867),
        grading_system="NA",
        max_pack_bytes=8 * 1024 * 1024,
    ),
    # Oregon
    "mt_bachelor": ResortConfig(
        resort_id="mt_bachelor",
        name="Mt. Bachelor",
        bbox=(-121.725, 43.957, -121.643, 44.020),
        grading_system="NA",
        max_pack_bytes=8 * 1024 * 1024,
    ),
}


def get_resort(resort_id: str) -> ResortConfig:
    key = resort_id.lower()
    if key not in RESORTS:
        raise KeyError(f"Unknown resort_id '{resort_id}'. Known: {sorted(RESORTS)}")
    return RESORTS[key]
