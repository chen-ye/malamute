"""MapLibre daylight, flat-light/night, and online aerial overlay style generators."""

from __future__ import annotations

import json
from pathlib import Path
from typing import Literal

from .graph_builder import GENERIC_POI_NAMES

StyleMode = Literal["daylight", "flatlight", "aerial"]

EXPECTED_LAYER_IDS = [
    "background",
    "glacier-fill",
    "glacier-edge",
    "scree-fill",
    "scree-edge",
    "bare-rock-fill",
    "bare-rock-edge",
    "trees",
    "trees-edge",
    "runs-corridor",
    "runs-gladed-wash",
    "terrain-hillshade",
    "bowls-fill",
    "bowls-gladed-pattern",
    "bowls-mogul-pattern",
    "bowls-outline",
    "contours-minor",
    "contours",
    "contours-labels",
    "cliffs-casing",
    "cliffs-line",
    "cliffs-teeth",
    "runs-lit-glow",
    "runs-halo",
    "runs-stroke",
    "runs-double-black-dash",
    "lifts-casing",
    "lifts-gondola",
    "lifts",
    "lifts-surface",
    "lifts-arrows",
    "runs-gladed-icons",
    "runs-moguls-icons",
    "runs-lit-icons",
    "pois-utility-icons",
    "bowls-labels",
    "runs-badges",
    "runs-labels",
    "lifts-labels",
    "pois-secondary-labels",
    "pois-labels",
    "peaks-labels",
]

GENERIC_POI_NAMES_LIST = sorted(GENERIC_POI_NAMES)


def _poi_icon_expr(default_sprite: str) -> list:
    return [
        "match",
        ["get", "category"],
        ["lodge", "alpine_hut", "chalet", "station", "building"],
        "poi-lodge",
        ["patrol", "mountain_rescue"],
        "poi-patrol",
        ["first_aid", "clinic", "ambulance_station"],
        "poi-first-aid",
        "shelter",
        "poi-shelter",
        ["restaurant", "fast_food", "food_court"],
        "poi-restaurant",
        "cafe",
        "poi-cafe",
        ["bar", "pub"],
        "poi-bar",
        ["ticket", "ticket_office"],
        "poi-ticket",
        ["rental", "ski_rental"],
        "poi-rental",
        "ski_school",
        "poi-ski-school",
        ["shuttle", "bus_stop", "bus_station"],
        "poi-shuttle",
        "viewpoint",
        "poi-viewpoint",
        "parking",
        "poi-parking",
        ["information", "info", "ranger_station"],
        "poi-information",
        ["toilets", "restroom", "restrooms", "wc"],
        "poi-toilets",
        default_sprite,
    ]

GONDOLA_AERIALWAY_TYPES = ["gondola", "cable_car", "mixed_lift"]
SURFACE_AERIALWAY_TYPES = [
    "t-bar",
    "j-bar",
    "platter",
    "rope_tow",
    "magic_carpet",
    "drag_lift",
]
NON_CHAIR_AERIALWAY_TYPES = GONDOLA_AERIALWAY_TYPES + SURFACE_AERIALWAY_TYPES


def _difficulty_color_expr(
    green: str,
    blue: str,
    red: str,
    black: str,
    snow_park: str,
    grading_system: str,
) -> list:
    return [
        "match",
        ["get", "difficulty"],
        "green",
        green,
        "blue",
        blue,
        "red",
        blue if grading_system == "NA" else red,
        "black",
        black,
        "double_black",
        black,
        "snow_park",
        snow_park,
        blue,
    ]


def _difficulty_badge_expr(grading_system: str) -> list:
    if grading_system == "EU":
        return [
            "match",
            ["get", "difficulty"],
            "green",
            "diff-eu-green",
            "blue",
            "diff-eu-blue",
            "red",
            "diff-eu-red",
            "black",
            "diff-eu-black",
            "double_black",
            "diff-eu-black",
            "snow_park",
            "diff-eu-park",
            "diff-eu-blue",
        ]
    return [
        "match",
        ["get", "difficulty"],
        "green",
        "diff-na-green",
        "blue",
        "diff-na-blue",
        "red",
        "diff-na-blue",
        "black",
        "diff-na-black",
        "double_black",
        "diff-na-double-black",
        "snow_park",
        "diff-na-park",
        "diff-na-blue",
    ]


def _lift_casing_width_at_zoom(gondola_w: float, chair_w: float, surface_w: float) -> list:
    return [
        "case",
        ["in", ["get", "aerialway"], ["literal", GONDOLA_AERIALWAY_TYPES]],
        gondola_w,
        ["in", ["get", "aerialway"], ["literal", SURFACE_AERIALWAY_TYPES]],
        surface_w,
        chair_w,
    ]


def _build_style(name: str, mode: StyleMode, grading_system: str) -> dict:
    is_night = mode == "flatlight"
    is_aerial = mode == "aerial"

    if is_aerial:
        bg = "#121922"
        hill_light = "#2C3E52"
        hill_shadow = "#06090E"
        hill_accent = "#0A1018"
        hill_exag = 0.65
        contour_ink = "#E2E8F0"
        contour_index_ink = "#F8FAFC"
        contour_label_ink = "#E2E8F0"
        glacier_contour_minor_ink = "#93D5FA"
        glacier_contour_major_ink = "#BAE6FD"
        glacier_contour_label_ink = "#BAE6FD"
        green = "#2EE07D"
        blue = "#3B82F6"
        red = "#FF4D4D"
        black = "#141B24"
        snow_park = "#FF8533"
        label_green = "#2EE07D"
        label_blue = "#60A5FA"
        label_red = "#FF6B6B"
        label_black = "#F8FAFC"
        label_park = "#FF8533"
        lift_gondola = "#7DD3FC"
        lift_chair = "#E8EEF5"
        lift_surface = "#E8EEF5"
        lift_label_ink = "#E8EEF5"
        lift_casing = "#0B1017"
        lift_casing_opacity = 0.88
        cliff_ink = "#F8FAFC"
        halo = "#0B1017"
        run_halo = "#FFFFFF"
        double_black_dash = "#FFFFFF"
        lit_glow_color = "#F59E0B"
        gladed_wash_color = "#142921"
        poi_ink = "#F8FAFC"
        poi_sec_ink = "#E2E8F0"
        label_halo_width = 2.8
        label_halo_blur = 0.35
        lift_arrow_sprite = "lifts-arrows-aerial"
        peak_sprite = "peak-triangle-aerial"
    elif is_night:
        bg = "#10151C"
        hill_light = "#2C3E52"
        hill_shadow = "#06090E"
        hill_accent = "#0A1018"
        hill_exag = 0.65
        contour_ink = "#2B3849"
        contour_index_ink = "#43566E"
        contour_label_ink = "#5F7083"
        glacier_contour_minor_ink = "#3D7BA6"
        glacier_contour_major_ink = "#5AA3D8"
        glacier_contour_label_ink = "#6BB2E4"
        green = "#31C274"
        blue = "#4E9AFF"
        red = "#F25A5A"
        black = "#F1F5F9"
        snow_park = "#E86A17"
        label_green = green
        label_blue = blue
        label_red = red
        label_black = black
        label_park = snow_park
        lift_gondola = "#6B8CAE"
        lift_chair = "#6B8CAE"
        lift_surface = "#6B8CAE"
        lift_label_ink = "#A8C4E0"
        lift_casing = "#0B1017"
        lift_casing_opacity = 0.86
        cliff_ink = "#A87B6C"
        halo = "#0B1017"
        run_halo = "#0B1017"
        double_black_dash = "#0B1017"
        lit_glow_color = "#FBBF24"
        gladed_wash_color = "#142921"
        poi_ink = "#F2F5F8"
        poi_sec_ink = "#C6D1DE"
        label_halo_width = 2.4
        label_halo_blur = 0.0
        lift_arrow_sprite = "lift-uphill-chevron"
        peak_sprite = "peak-triangle"
    else:
        bg = "#F2F5F7"
        hill_light = "#FFFFFF"
        hill_shadow = "#B4C4D4"
        hill_accent = "#7E94AA"
        hill_exag = 0.58
        contour_ink = "#B8C4CE"
        contour_index_ink = "#8FA0B0"
        contour_label_ink = "#7B8A99"
        glacier_contour_minor_ink = "#6FAED4"
        glacier_contour_major_ink = "#3B82B6"
        glacier_contour_label_ink = "#3B82B6"
        green = "#15844A"
        blue = "#0E63E5"
        red = "#D92626"
        black = "#18202A"
        snow_park = "#E86A17"
        label_green = green
        label_blue = blue
        label_red = red
        label_black = black
        label_park = snow_park
        lift_gondola = "#4A5968"
        lift_chair = "#4A5968"
        lift_surface = "#4A5968"
        lift_label_ink = "#4A5968"
        lift_casing = "#FFFFFF"
        lift_casing_opacity = 0.78
        cliff_ink = "#6E564D"
        halo = "#FFFFFF"
        run_halo = "#FFFFFF"
        double_black_dash = "#FFFFFF"
        lit_glow_color = "#F59E0B"
        gladed_wash_color = "#AFCFB5"
        poi_ink = "#111821"
        poi_sec_ink = "#364152"
        label_halo_width = 2.2
        label_halo_blur = 0.0
        lift_arrow_sprite = "lift-uphill-chevron"
        peak_sprite = "peak-triangle"

    difficulty_color = _difficulty_color_expr(
        green, blue, red, black, snow_park, grading_system
    )
    label_difficulty_color = _difficulty_color_expr(
        label_green, label_blue, label_red, label_black, label_park, grading_system
    )
    badge_image_expr = _difficulty_badge_expr(grading_system)
    nth_expr = [
        "coalesce",
        ["get", "nth_line"],
        ["case", ["==", ["get", "is_major"], True], 5, 1],
    ]

    hidden_layout = {"visibility": "none"} if is_aerial else {}

    return {
        "version": 8,
        "name": name,
        "metadata": {"malamute:grading_system": grading_system},
        "glyphs": "asset://glyphs/{fontstack}/{range}.pbf",
        "sources": {
            "terrain-dem": {
                "type": "raster-dem",
                "url": "mbtiles:///__DEM_MBTILES__",
                "encoding": "terrarium",
                "tileSize": 256,
                "minzoom": 8,
                "maxzoom": 13,
            },
            "ski-vector": {
                "type": "vector",
                "url": "mbtiles:///__VECTOR_MBTILES__",
            },
        },
        "layers": [
            {
                "id": "background",
                "type": "background",
                "paint": {"background-color": bg},
            },
            {
                "id": "glacier-fill",
                "type": "fill",
                "source": "ski-vector",
                "source-layer": "landcover",
                "minzoom": 8,
                "filter": ["==", ["get", "kind"], "glacier"],
                **({"layout": dict(hidden_layout)} if hidden_layout else {}),
                "paint": {
                    "fill-color": "#18344B" if is_night else "#D6ECF9",
                    "fill-opacity": 0.88 if is_night else 0.85,
                },
            },
            {
                "id": "glacier-edge",
                "type": "line",
                "source": "ski-vector",
                "source-layer": "landcover",
                "minzoom": 12.0,
                "filter": ["==", ["get", "kind"], "glacier"],
                "paint": {
                    "line-color": (
                        "#93D5FA"
                        if is_aerial
                        else ("#2D587A" if is_night else "#9BC2DB")
                    ),
                    "line-width": 1.0 if is_aerial else 0.9,
                    "line-dasharray": [4, 2],
                    "line-opacity": (
                        0.55
                        if is_aerial
                        else (0.78 if is_night else 0.75)
                    ),
                },
            },
            {
                "id": "scree-fill",
                "type": "fill",
                "source": "ski-vector",
                "source-layer": "landcover",
                "minzoom": 10.5,
                "filter": ["==", ["get", "kind"], "scree"],
                **({"layout": dict(hidden_layout)} if hidden_layout else {}),
                "paint": {
                    "fill-color": "#19202B" if is_night else "#E7EBEE",
                    "fill-opacity": 0.82 if is_night else 0.80,
                },
            },
            {
                "id": "scree-edge",
                "type": "line",
                "source": "ski-vector",
                "source-layer": "landcover",
                "minzoom": 12.5,
                "filter": ["==", ["get", "kind"], "scree"],
                **({"layout": dict(hidden_layout)} if hidden_layout else {}),
                "paint": {
                    "line-color": "#2C3646" if is_night else "#C8D0D8",
                    "line-width": 0.7,
                    "line-dasharray": [1.5, 2.5],
                    "line-opacity": 0.60 if is_night else 0.55,
                },
            },
            {
                "id": "bare-rock-fill",
                "type": "fill",
                "source": "ski-vector",
                "source-layer": "landcover",
                "minzoom": 10.5,
                "filter": ["==", ["get", "kind"], "bare_rock"],
                **({"layout": dict(hidden_layout)} if hidden_layout else {}),
                "paint": {
                    "fill-color": "#263040" if is_night else "#D2D7DC",
                    "fill-opacity": 0.88 if is_night else 0.85,
                },
            },
            {
                "id": "bare-rock-edge",
                "type": "line",
                "source": "ski-vector",
                "source-layer": "landcover",
                "minzoom": 12.0,
                "filter": ["==", ["get", "kind"], "bare_rock"],
                **({"layout": dict(hidden_layout)} if hidden_layout else {}),
                "paint": {
                    "line-color": "#3A4960" if is_night else "#A3AEBA",
                    "line-width": 0.9,
                    "line-opacity": 0.74 if is_night else 0.72,
                },
            },
            {
                "id": "trees",
                "type": "fill",
                "source": "ski-vector",
                "source-layer": "trees",
                "minzoom": 8,
                **({"layout": dict(hidden_layout)} if hidden_layout else {}),
                "paint": {
                    "fill-color": "#193129" if is_night else "#C6DBC9",
                    "fill-opacity": (
                        ["interpolate", ["linear"], ["zoom"], 10, 0.76, 12, 0.90, 15, 0.94]
                        if is_night
                        else ["interpolate", ["linear"], ["zoom"], 10, 0.74, 12, 0.89, 15, 0.93]
                    ),
                },
            },
            {
                "id": "trees-edge",
                "type": "line",
                "source": "ski-vector",
                "source-layer": "trees",
                "minzoom": 12.0,
                **({"layout": dict(hidden_layout)} if hidden_layout else {}),
                "paint": {
                    "line-color": "#213D32" if is_night else "#C6DBC9",
                    "line-width": ["interpolate", ["linear"], ["zoom"], 12, 0.6, 15, 1.1],
                    "line-opacity": 0.18,
                },
            },
            {
                "id": "runs-corridor",
                "type": "line",
                "source": "ski-vector",
                "source-layer": "runs",
                "minzoom": 11.5,
                "filter": ["!=", ["get", "is_gladed"], True],
                "layout": {
                    **({"visibility": "none"} if is_aerial else {}),
                    "line-cap": "round",
                    "line-join": "round",
                },
                "paint": {
                    "line-color": bg,
                    "line-width": [
                        "interpolate",
                        ["exponential", 1.5],
                        ["zoom"],
                        11.5,
                        4.5,
                        13,
                        8.5,
                        14.5,
                        14.0,
                        16,
                        22.0,
                    ],
                    "line-opacity": ["interpolate", ["linear"], ["zoom"], 11.5, 0.55, 13, 0.85, 15, 0.92],
                    "line-blur": ["interpolate", ["linear"], ["zoom"], 11.5, 0.5, 14, 1.5, 16, 2.5],
                },
            },
            {
                "id": "runs-gladed-wash",
                "type": "line",
                "source": "ski-vector",
                "source-layer": "runs",
                "minzoom": 11.5,
                "filter": ["==", ["get", "is_gladed"], True],
                "layout": {
                    **({"visibility": "none"} if is_aerial else {}),
                    "line-cap": "round",
                    "line-join": "round",
                },
                "paint": {
                    "line-color": gladed_wash_color,
                    "line-width": [
                        "interpolate",
                        ["exponential", 1.5],
                        ["zoom"],
                        11.5,
                        4.5,
                        13,
                        8.5,
                        14.5,
                        14.0,
                        16,
                        22.0,
                    ],
                    "line-opacity": ["interpolate", ["linear"], ["zoom"], 11.5, 0.36, 13, 0.52, 15, 0.60],
                    "line-blur": ["interpolate", ["linear"], ["zoom"], 11.5, 0.5, 14, 1.5, 16, 2.5],
                },
            },
            {
                "id": "terrain-hillshade",
                "type": "hillshade",
                "source": "terrain-dem",
                "minzoom": 8,
                **({"layout": dict(hidden_layout)} if hidden_layout else {}),
                "paint": {
                    "hillshade-highlight-color": hill_light,
                    "hillshade-shadow-color": hill_shadow,
                    "hillshade-accent-color": hill_accent,
                    "hillshade-exaggeration": hill_exag,
                    "hillshade-illumination-direction": 315,
                },
            },
            {
                "id": "bowls-fill",
                "type": "fill",
                "source": "ski-vector",
                "source-layer": "bowls",
                "minzoom": 11.2,
                "paint": {
                    "fill-color": difficulty_color,
                    "fill-opacity": (
                        ["interpolate", ["linear"], ["zoom"], 11.2, 0.08, 13, 0.11, 15, 0.14]
                        if is_aerial
                        else (
                            ["interpolate", ["linear"], ["zoom"], 11.2, 0.09, 13, 0.13, 15, 0.17]
                            if is_night
                            else ["interpolate", ["linear"], ["zoom"], 11.2, 0.10, 13, 0.13, 15, 0.16]
                        )
                    ),
                },
            },
            {
                "id": "bowls-gladed-pattern",
                "type": "fill",
                "source": "ski-vector",
                "source-layer": "bowls",
                "minzoom": 11.8,
                "filter": ["==", ["get", "is_gladed"], True],
                "paint": {
                    "fill-pattern": "pattern-glade",
                    "fill-opacity": 0.45 if is_aerial else (0.55 if is_night else 0.50),
                },
            },
            {
                "id": "bowls-mogul-pattern",
                "type": "fill",
                "source": "ski-vector",
                "source-layer": "bowls",
                "minzoom": 11.8,
                "filter": ["==", ["get", "is_mogul"], True],
                "paint": {
                    "fill-pattern": "pattern-mogul",
                    "fill-opacity": 0.45 if is_aerial else (0.55 if is_night else 0.50),
                },
            },
            {
                "id": "bowls-outline",
                "type": "line",
                "source": "ski-vector",
                "source-layer": "bowls",
                "minzoom": 11.8,
                "paint": {
                    "line-color": label_difficulty_color if is_aerial else difficulty_color,
                    "line-width": ["interpolate", ["linear"], ["zoom"], 11.8, 1.0, 14.5, 1.6],
                    "line-dasharray": [4.0, 2.5],
                    "line-opacity": 0.72 if is_aerial else (0.62 if is_night else 0.58),
                },
            },
            {
                "id": "contours-minor",
                "type": "line",
                "source": "ski-vector",
                "source-layer": "contours",
                "minzoom": 13.2,
                "filter": ["<", nth_expr, 5],
                "paint": {
                    "line-color": [
                        "case",
                        ["==", ["get", "is_glacier"], True],
                        glacier_contour_minor_ink,
                        contour_ink,
                    ],
                    "line-width": 0.6,
                    "line-opacity": (
                        ["interpolate", ["linear"], ["zoom"], 13.2, 0.0, 14.0, 0.18, 15.5, 0.28]
                        if is_aerial
                        else ["interpolate", ["linear"], ["zoom"], 13.2, 0.0, 14.0, 0.35, 15.5, 0.52]
                    ),
                },
            },
            {
                "id": "contours",
                "type": "line",
                "source": "ski-vector",
                "source-layer": "contours",
                "minzoom": 12,
                "filter": [">=", nth_expr, 5],
                "paint": {
                    "line-color": [
                        "case",
                        ["==", ["get", "is_glacier"], True],
                        glacier_contour_major_ink,
                        ["==", nth_expr, 10],
                        contour_index_ink,
                        contour_ink,
                    ],
                    "line-width": [
                        "case",
                        ["==", nth_expr, 10],
                        1.3 if is_aerial else 1.5,
                        1.0 if is_aerial else 1.1,
                    ],
                    "line-opacity": (
                        ["interpolate", ["linear"], ["zoom"], 12.0, 0.22, 13.5, 0.34, 15.0, 0.44]
                        if is_aerial
                        else ["interpolate", ["linear"], ["zoom"], 12.0, 0.45, 13.5, 0.65, 15.0, 0.78]
                    ),
                },
            },
            {
                "id": "contours-labels",
                "type": "symbol",
                "source": "ski-vector",
                "source-layer": "contours",
                "minzoom": 13.5,
                "filter": [
                    "all",
                    [">=", nth_expr, 5],
                    ["any", ["==", nth_expr, 10], ["!", ["has", "nth_line"]]],
                ],
                "layout": {
                    "symbol-placement": "line",
                    "symbol-spacing": 420,
                    "text-field": ["concat", ["to-string", ["get", "ele"]], "m"],
                    "text-font": ["Roboto Medium"],
                    "text-size": ["interpolate", ["linear"], ["zoom"], 13.5, 9.5, 15.5, 10.5],
                    "text-max-angle": 25,
                    "text-padding": 8,
                },
                "paint": {
                    "text-color": [
                        "case",
                        ["==", ["get", "is_glacier"], True],
                        glacier_contour_label_ink,
                        contour_label_ink,
                    ],
                    "text-opacity": 0.85,
                    "text-halo-color": "#0B1017" if is_aerial else bg,
                    "text-halo-width": 2.8 if is_aerial else 1.8,
                    "text-halo-blur": 0.35 if is_aerial else 0.0,
                },
            },
            {
                "id": "cliffs-casing",
                "type": "line",
                "source": "ski-vector",
                "source-layer": "cliffs",
                "minzoom": 11.8,
                "layout": {
                    **({"visibility": "none"} if not is_aerial else {}),
                    "line-cap": "round",
                    "line-join": "round",
                },
                "paint": {
                    "line-color": "#0B1017",
                    "line-width": ["interpolate", ["linear"], ["zoom"], 11.8, 2.8, 14, 3.4, 16, 4.0],
                    "line-opacity": 0.88,
                },
            },
            {
                "id": "cliffs-line",
                "type": "line",
                "source": "ski-vector",
                "source-layer": "cliffs",
                "minzoom": 11.8,
                "layout": {"line-cap": "round", "line-join": "round"},
                "paint": {
                    "line-color": cliff_ink,
                    "line-width": (
                        ["interpolate", ["linear"], ["zoom"], 11.8, 1.2, 14, 1.6, 16, 2.1]
                        if is_aerial
                        else ["interpolate", ["linear"], ["zoom"], 11.8, 1.1, 14, 1.5, 16, 2.0]
                    ),
                    "line-opacity": 0.94 if is_aerial else (0.86 if is_night else 0.88),
                },
            },
            {
                "id": "cliffs-teeth",
                "type": "line",
                "source": "ski-vector",
                "source-layer": "cliffs",
                "minzoom": 12.5,
                "layout": {"line-cap": "butt", "line-join": "miter"},
                "paint": {
                    "line-color": cliff_ink,
                    "line-width": (
                        ["interpolate", ["linear"], ["zoom"], 12.5, 3.4, 15, 4.6]
                        if is_aerial
                        else ["interpolate", ["linear"], ["zoom"], 12.5, 3.2, 15, 4.4]
                    ),
                    "line-offset": (
                        ["interpolate", ["linear"], ["zoom"], 12.5, 1.8, 15, 2.4]
                        if is_aerial
                        else ["interpolate", ["linear"], ["zoom"], 12.5, 1.7, 15, 2.3]
                    ),
                    "line-dasharray": [0.32, 1.25],
                    "line-opacity": 0.88 if is_aerial else (0.74 if is_night else 0.76),
                },
            },
            {
                "id": "runs-lit-glow",
                "type": "line",
                "source": "ski-vector",
                "source-layer": "runs",
                "minzoom": 11.0,
                "filter": ["==", ["get", "lit"], True],
                "layout": {"line-cap": "round", "line-join": "round"},
                "paint": {
                    "line-color": lit_glow_color,
                    "line-width": ["interpolate", ["linear"], ["zoom"], 11, 7.5, 13, 10.5, 15.5, 13.5],
                    "line-opacity": 0.38 if is_night else (0.34 if is_aerial else 0.28),
                    "line-blur": ["interpolate", ["linear"], ["zoom"], 11, 1.8, 14, 3.0, 16, 4.0],
                },
            },
            {
                "id": "runs-halo",
                "type": "line",
                "source": "ski-vector",
                "source-layer": "runs",
                "layout": {"line-cap": "round", "line-join": "round"},
                "paint": {
                    "line-color": run_halo,
                    **(
                        {
                            "line-opacity": [
                                "match",
                                ["get", "difficulty"],
                                "black",
                                0.92,
                                "double_black",
                                0.92,
                                0.94,
                            ]
                        }
                        if is_aerial
                        else {}
                    ),
                    "line-width": (
                        ["interpolate", ["linear"], ["zoom"], 11, 4.8, 13, 6.8, 15.5, 8.6]
                        if is_aerial
                        else (
                            ["interpolate", ["linear"], ["zoom"], 11, 4.0, 13, 5.8, 15.5, 7.6]
                            if is_night
                            else ["interpolate", ["linear"], ["zoom"], 11, 3.8, 13, 5.6, 15.5, 7.2]
                        )
                    ),
                },
            },
            {
                "id": "runs-stroke",
                "type": "line",
                "source": "ski-vector",
                "source-layer": "runs",
                "layout": {"line-cap": "round", "line-join": "round"},
                "paint": {
                    "line-color": difficulty_color,
                    "line-width": (
                        ["interpolate", ["linear"], ["zoom"], 11, 2.4, 13, 3.4, 15.5, 4.4]
                        if is_aerial
                        else ["interpolate", ["linear"], ["zoom"], 11, 2.0, 13, 3.0, 15.5, 4.0]
                    ),
                },
            },
            {
                "id": "runs-double-black-dash",
                "type": "line",
                "source": "ski-vector",
                "source-layer": "runs",
                "filter": ["==", ["get", "difficulty"], "double_black"],
                "layout": {"line-cap": "butt", "line-join": "round"},
                "paint": {
                    "line-color": double_black_dash,
                    "line-width": 1.2,
                    "line-dasharray": [2.0, 2.5],
                },
            },
            {
                "id": "lifts-casing",
                "type": "line",
                "source": "ski-vector",
                "source-layer": "lifts",
                "layout": {"line-cap": "round", "line-join": "round"},
                "paint": {
                    "line-color": lift_casing,
                    "line-opacity": lift_casing_opacity,
                    "line-width": [
                        "interpolate",
                        ["linear"],
                        ["zoom"],
                        11,
                        _lift_casing_width_at_zoom(4.2, 3.2, 2.4),
                        14,
                        _lift_casing_width_at_zoom(5.4, 4.2, 3.0),
                        16,
                        _lift_casing_width_at_zoom(6.2, 4.8, 3.4),
                    ],
                },
            },
            {
                "id": "lifts-gondola",
                "type": "line",
                "source": "ski-vector",
                "source-layer": "lifts",
                "filter": ["in", ["get", "aerialway"], ["literal", GONDOLA_AERIALWAY_TYPES]],
                "layout": {"line-cap": "round", "line-join": "round"},
                "paint": {
                    "line-color": lift_gondola,
                    "line-width": ["interpolate", ["linear"], ["zoom"], 11, 2.5, 14, 3.4, 16, 4.0],
                },
            },
            {
                "id": "lifts",
                "type": "line",
                "source": "ski-vector",
                "source-layer": "lifts",
                "filter": ["!", ["in", ["get", "aerialway"], ["literal", NON_CHAIR_AERIALWAY_TYPES]]],
                "layout": {"line-cap": "butt", "line-join": "round"},
                "paint": {
                    "line-color": lift_chair,
                    "line-width": ["interpolate", ["linear"], ["zoom"], 11, 1.8, 14, 2.4, 16, 2.8],
                    "line-dasharray": [3.2, 2.2],
                },
            },
            {
                "id": "lifts-surface",
                "type": "line",
                "source": "ski-vector",
                "source-layer": "lifts",
                "filter": ["in", ["get", "aerialway"], ["literal", SURFACE_AERIALWAY_TYPES]],
                "layout": {"line-cap": "butt", "line-join": "round"},
                "paint": {
                    "line-color": lift_surface,
                    "line-width": ["interpolate", ["linear"], ["zoom"], 11, 1.2, 14, 1.6, 16, 2.0],
                    "line-dasharray": [1.6, 2.2],
                    "line-opacity": 0.78 if is_aerial else (0.72 if is_night else 0.68),
                },
            },
            {
                "id": "lifts-arrows",
                "type": "symbol",
                "source": "ski-vector",
                "source-layer": "lifts",
                "minzoom": 12.5,
                "layout": {
                    "symbol-placement": "line",
                    "symbol-spacing": ["interpolate", ["linear"], ["zoom"], 12.5, 96, 15, 72],
                    "icon-image": lift_arrow_sprite,
                    "icon-size": ["interpolate", ["linear"], ["zoom"], 12.5, 0.78, 15, 1.0],
                    "icon-rotation-alignment": "map",
                    "icon-pitch-alignment": "map",
                    "icon-keep-upright": False,
                    "icon-allow-overlap": True,
                    "icon-ignore-placement": True,
                },
            },
            {
                "id": "runs-gladed-icons",
                "type": "symbol",
                "source": "ski-vector",
                "source-layer": "runs",
                "minzoom": 13.4,
                "filter": ["==", ["get", "is_gladed"], True],
                "layout": {
                    "symbol-placement": "line",
                    "symbol-spacing": 120,
                    "icon-image": "run-attr-glade",
                    "icon-size": ["interpolate", ["linear"], ["zoom"], 13.4, 0.72, 15.5, 0.90],
                    "icon-rotation-alignment": "viewport",
                    "icon-pitch-alignment": "viewport",
                    "icon-keep-upright": True,
                    "icon-allow-overlap": False,
                    "icon-padding": 2,
                },
            },
            {
                "id": "runs-moguls-icons",
                "type": "symbol",
                "source": "ski-vector",
                "source-layer": "runs",
                "minzoom": 13.4,
                "filter": ["==", ["get", "is_mogul"], True],
                "layout": {
                    "symbol-placement": "line",
                    "symbol-spacing": 120,
                    "icon-image": "run-attr-mogul",
                    "icon-size": ["interpolate", ["linear"], ["zoom"], 13.4, 0.72, 15.5, 0.90],
                    "icon-rotation-alignment": "viewport",
                    "icon-pitch-alignment": "viewport",
                    "icon-keep-upright": True,
                    "icon-allow-overlap": False,
                    "icon-padding": 2,
                },
            },
            {
                "id": "runs-lit-icons",
                "type": "symbol",
                "source": "ski-vector",
                "source-layer": "runs",
                "minzoom": 13.4,
                "filter": ["==", ["get", "lit"], True],
                "layout": {
                    "symbol-placement": "line",
                    "symbol-spacing": 120,
                    "icon-image": "run-attr-lit",
                    "icon-size": ["interpolate", ["linear"], ["zoom"], 13.4, 0.72, 15.5, 0.90],
                    "icon-rotation-alignment": "viewport",
                    "icon-pitch-alignment": "viewport",
                    "icon-keep-upright": True,
                    "icon-allow-overlap": False,
                    "icon-padding": 2,
                },
            },
            {
                "id": "pois-utility-icons",
                "type": "symbol",
                "source": "ski-vector",
                "source-layer": "pois",
                "minzoom": 14.8,
                "filter": ["==", ["get", "poi_tier"], 3],
                "layout": {
                    "symbol-placement": "point",
                    "symbol-sort-key": 4,
                    "icon-image": _poi_icon_expr("poi-information"),
                    "icon-size": ["interpolate", ["linear"], ["zoom"], 14.8, 0.78, 16.0, 0.92],
                    "icon-padding": 10,
                    "icon-allow-overlap": False,
                    "icon-ignore-placement": False,
                },
            },
            {
                "id": "bowls-labels",
                "type": "symbol",
                "source": "ski-vector",
                "source-layer": "bowls",
                "minzoom": 12.2,
                "filter": [
                    "all",
                    ["!=", ["coalesce", ["get", "name"], ""], ""],
                    ["!=", ["slice", ["coalesce", ["get", "name"], ""], 0, 4], "Run "],
                ],
                "layout": {
                    "symbol-placement": "point",
                    "text-field": ["upcase", ["get", "name"]],
                    "text-font": ["Roboto Bold"],
                    "text-size": ["interpolate", ["linear"], ["zoom"], 12.2, 10.5, 15, 13.0],
                    "text-letter-spacing": 0.08,
                    "text-max-width": 8,
                    "text-padding": 6,
                },
                "paint": {
                    "text-color": label_difficulty_color,
                    "text-halo-color": halo,
                    "text-halo-width": label_halo_width,
                    "text-halo-blur": label_halo_blur,
                },
            },
            {
                "id": "runs-badges",
                "type": "symbol",
                "source": "ski-vector",
                "source-layer": "runs",
                "minzoom": 13.0,
                "layout": {
                    "symbol-placement": "line",
                    "symbol-spacing": 360,
                    "icon-image": badge_image_expr,
                    "icon-size": ["interpolate", ["linear"], ["zoom"], 13.0, 0.82, 15.0, 1.0],
                    "icon-rotation-alignment": "viewport",
                    "icon-pitch-alignment": "viewport",
                    "icon-allow-overlap": False,
                    "icon-padding": 14,
                },
            },
            {
                "id": "runs-labels",
                "type": "symbol",
                "source": "ski-vector",
                "source-layer": "runs",
                "minzoom": 12.2,
                "filter": [
                    "any",
                    ["!=", ["coalesce", ["get", "piste_ref"], ""], ""],
                    [
                        "all",
                        ["!=", ["coalesce", ["get", "name"], ""], ""],
                        ["!=", ["slice", ["coalesce", ["get", "name"], ""], 0, 4], "Run "],
                    ],
                ],
                "layout": {
                    "symbol-placement": "line",
                    "symbol-spacing": 340,
                    "text-field": [
                        "case",
                        [
                            "all",
                            ["!=", ["coalesce", ["get", "piste_ref"], ""], ""],
                            ["!=", ["coalesce", ["get", "name"], ""], ""],
                            ["!=", ["slice", ["coalesce", ["get", "name"], ""], 0, 4], "Run "],
                        ],
                        ["concat", ["get", "piste_ref"], " · ", ["get", "name"]],
                        ["!=", ["coalesce", ["get", "piste_ref"], ""], ""],
                        ["get", "piste_ref"],
                        ["get", "name"],
                    ],
                    "text-font": ["Roboto Bold"],
                    "text-size": ["interpolate", ["linear"], ["zoom"], 12.2, 11, 15, 13.5],
                    "text-max-angle": 30,
                    "text-padding": 10,
                },
                "paint": {
                    "text-color": label_difficulty_color,
                    "text-halo-color": halo,
                    "text-halo-width": label_halo_width,
                    "text-halo-blur": label_halo_blur,
                },
            },
            {
                "id": "lifts-labels",
                "type": "symbol",
                "source": "ski-vector",
                "source-layer": "lifts",
                "minzoom": 12.0,
                "filter": [
                    "all",
                    ["!=", ["coalesce", ["get", "name"], ""], ""],
                    ["!=", ["slice", ["coalesce", ["get", "name"], ""], 0, 5], "Lift "],
                ],
                "layout": {
                    "symbol-placement": "line",
                    "symbol-spacing": 360,
                    "text-field": ["upcase", ["get", "name"]],
                    "text-font": ["Roboto Medium"],
                    "text-size": ["interpolate", ["linear"], ["zoom"], 12.0, 9.5, 15, 11.5],
                    "text-letter-spacing": 0.06,
                    "text-offset": [0, -1.35],
                    "text-max-angle": 28,
                    "text-padding": 10,
                },
                "paint": {
                    "text-color": lift_label_ink,
                    "text-halo-color": halo,
                    "text-halo-width": label_halo_width,
                    "text-halo-blur": label_halo_blur,
                },
            },
            {
                "id": "pois-secondary-labels",
                "type": "symbol",
                "source": "ski-vector",
                "source-layer": "pois",
                "minzoom": 13.8,
                "filter": ["==", ["get", "poi_tier"], 2],
                "layout": {
                    "symbol-placement": "point",
                    "symbol-sort-key": 3,
                    "icon-image": _poi_icon_expr("poi-restaurant"),
                    "icon-anchor": "bottom",
                    "icon-size": ["interpolate", ["linear"], ["zoom"], 13.8, 0.85, 15.5, 1.0],
                    "icon-padding": 6,
                    "text-optional": True,
                    "text-field": ["step", ["zoom"], "", 14.2, ["get", "name"]],
                    "text-font": ["Roboto Medium"],
                    "text-size": ["interpolate", ["linear"], ["zoom"], 14.2, 10.5, 15.5, 11.5],
                    "text-padding": 6,
                    "text-anchor": "top",
                    "text-offset": [0, 0.25],
                    "text-max-width": 9,
                },
                "paint": {
                    "text-color": poi_sec_ink,
                    "text-halo-color": halo,
                    "text-halo-width": 2.8 if is_aerial else 2.0,
                    "text-halo-blur": label_halo_blur,
                },
            },
            {
                "id": "pois-labels",
                "type": "symbol",
                "source": "ski-vector",
                "source-layer": "pois",
                "minzoom": 11.4,
                "filter": [
                    "all",
                    ["==", ["coalesce", ["get", "poi_tier"], 1], 1],
                    ["!=", ["get", "kind"], "peak"],
                    ["!=", ["get", "category"], "peak"],
                    [
                        "!",
                        [
                            "in",
                            ["downcase", ["coalesce", ["get", "name"], ""]],
                            ["literal", GENERIC_POI_NAMES_LIST],
                        ],
                    ],
                ],
                "layout": {
                    "symbol-placement": "point",
                    "symbol-sort-key": 2,
                    "icon-image": _poi_icon_expr("poi-lodge"),
                    "icon-anchor": "bottom",
                    "text-anchor": "top",
                    "text-offset": [0, 0.3],
                    "text-field": ["get", "name"],
                    "text-font": ["Roboto Bold"],
                    "text-size": ["interpolate", ["linear"], ["zoom"], 11.4, 11.5, 15, 13.5],
                    "text-padding": 6,
                    "text-max-width": 9,
                },
                "paint": {
                    "text-color": poi_ink,
                    "text-halo-color": halo,
                    "text-halo-width": 2.8 if is_aerial else 2.4,
                    "text-halo-blur": label_halo_blur,
                },
            },
            {
                "id": "peaks-labels",
                "type": "symbol",
                "source": "ski-vector",
                "source-layer": "pois",
                "minzoom": 11.0,
                "filter": ["==", ["get", "kind"], "peak"],
                "layout": {
                    "symbol-placement": "point",
                    "symbol-sort-key": 1,
                    "icon-image": peak_sprite,
                    "icon-anchor": "bottom",
                    "text-anchor": "top",
                    "text-offset": [0, 0.35],
                    "text-field": [
                        "format",
                        ["get", "name"],
                        {},
                        "\n",
                        {},
                        ["concat", ["to-string", ["get", "ele"]], "m"],
                        {"font-scale": 0.84, "text-font": ["literal", ["Roboto Medium"]]},
                    ],
                    "text-font": ["Roboto Bold"],
                    "text-size": 11.5,
                    "text-padding": 6,
                    "text-max-width": 9,
                },
                "paint": {
                    "text-color": poi_ink,
                    "text-halo-color": halo,
                    "text-halo-width": 2.8 if is_aerial else 2.4,
                    "text-halo-blur": label_halo_blur,
                },
            },
        ],
    }


def build_daylight_style(grading_system: str = "NA") -> dict:
    return _build_style("Malamute Daylight", "daylight", grading_system)


def build_flatlight_style(grading_system: str = "NA") -> dict:
    return _build_style("Malamute Flatlight", "flatlight", grading_system)


def build_aerial_style(grading_system: str = "NA") -> dict:
    return _build_style("Malamute Aerial", "aerial", grading_system)


def write_styles(out_dir: Path, grading_system: str) -> tuple[Path, Path]:
    out_dir.mkdir(parents=True, exist_ok=True)
    day_path = out_dir / "style_daylight.json"
    night_path = out_dir / "style_flatlight.json"
    day_path.write_text(
        json.dumps(build_daylight_style(grading_system), indent=2), encoding="utf-8"
    )
    night_path.write_text(
        json.dumps(build_flatlight_style(grading_system), indent=2), encoding="utf-8"
    )
    return day_path, night_path


def write_aerial_style(out_dir: Path, grading_system: str = "NA") -> Path:
    out_dir.mkdir(parents=True, exist_ok=True)
    aerial_path = out_dir / "style_aerial.json"
    aerial_path.write_text(
        json.dumps(build_aerial_style(grading_system), indent=2), encoding="utf-8"
    )
    return aerial_path


def write_all_styles(out_dir: Path, grading_system: str = "NA") -> tuple[Path, Path, Path]:
    day_path, night_path = write_styles(out_dir, grading_system)
    aerial_path = write_aerial_style(out_dir, grading_system)
    return day_path, night_path, aerial_path


def write_aerial_eu_style(out_dir: Path) -> Path:
    out_dir.mkdir(parents=True, exist_ok=True)
    aerial_eu_path = out_dir / "style_aerial_eu.json"
    aerial_eu_path.write_text(
        json.dumps(build_aerial_style("EU"), indent=2), encoding="utf-8"
    )
    return aerial_eu_path


def write_android_styles(out_dir: Path) -> tuple[Path, Path, Path, Path]:
    day_path, night_path, aerial_path = write_all_styles(out_dir, "NA")
    aerial_eu_path = write_aerial_eu_style(out_dir)
    return day_path, night_path, aerial_path, aerial_eu_path
