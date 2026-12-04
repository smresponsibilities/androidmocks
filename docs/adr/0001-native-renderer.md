# ADR 0001: Native renderer

Status: proposed.

Context: accurate device geometry and PBR are core. Decision: spike Filament with isolated adapter; raw GL is fallback if timing or compatibility fails. Tradeoff: native lifecycle complexity. Gate: B02/B04 physical evidence and transparent readback.
