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
}


def get_resort(resort_id: str) -> ResortConfig:
    key = resort_id.lower()
    if key not in RESORTS:
        raise KeyError(f"Unknown resort_id '{resort_id}'. Known: {sorted(RESORTS)}")
    return RESORTS[key]
