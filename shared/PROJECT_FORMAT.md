# SmartCut project transfer file (`*.smartcut.json`, format v1)

Moves a project between devices (desktop ↔ Android) (FR-18). It is a UTF-8 JSON document:

```json
{
  "format": "smartcut-project",
  "version": 1,
  "exportedAt": "2026-12-16T10:00:00Z",
  "app": "SmartCut Desktop 1.0.0",
  "project":   { "id": "...", "code": "PRJ-0001", "name": "...", "customer": null, "status": "draft",
                 "revision": 3, "settings": { /* SolverSettings, see below */ }, "note": null,
                 "createdAt": "...", "updatedAt": "..." },
  "materials": [ { "id": "...", "name": "Glass 6mm", "kind": "2d", "thickness": 6, "hasGrain": false, "note": null,
                   "profileHeight": null } ],
  "stock":     [ { "id": "...", "materialId": "...", "kind": "2d", "label": "Glass 6mm 3000×6000",
                   "length": 6000, "width": 3000, "quantity": 100, "unitPrice": null, "currency": null, "note": null } ],
  "parts":     [ { "id": "...", "code": "A", "name": "Window A", "materialId": "...", "kind": "2d",
                   "length": 1500, "width": 1200, "quantity": 80, "rotation": "allowed", "followGrain": false, "note": null,
                   "shape": { "type": "trapezoid", "top": 600, "offset": 300 } } ],
  "solutions": [ { "id": "...", "inputRevision": 3, "objective": "min-waste", "label": "...", "status": "complete",
                   "approval": "candidate", "metrics": { }, "plans": [ ], "inputSnapshot": { }, "settings": { },
                   "solverVersion": "smartcut-core 1.0.0", "notes": [], "createdAt": "..." } ]
}
```

* `stock` holds only the stock records of the project's materials. On import it is **not** merged into the target
  inventory unless the user chooses to. Inventory counts belong to each device.
* Import rules: a material with the same `id` is reused; a material with a different `id` but the same `name` and `kind`
  is mapped to the existing one; otherwise it is created. A project whose `code` already exists is imported with a
  new id and the code suffix `-IMPORTED-n`. Imported solutions keep `approval` = `candidate` (approval never moves between devices).
* `SolverSettings` keys: `kerf, scoringAllowance, trim, minRemnant, allowRotation, cuttingMethod ('saw'|'glass'|'shear'|'cnc'),
  guillotine, timeLimitMs, setupWeight, balancedMaterialWeight, balancedOperationsWeight, costPerCut, preferRemnants, seed`.
* `plans` use the engine `Plan` structure (see `desktop/src/core/types.ts`).
* `shape` and `profileHeight` are optional (added with database schema v2; the format version stays 1). A file without
  them imports as before: every part is a rectangle (2D) or has square ends (1D). An older SmartCut ignores them.

## Part shapes

A part's `length` × `width` is always its **bounding box**; `shape` describes the outline inside it.
Local coordinates: origin at the top-left of the box, X along the length, Y along the width, **Y pointing down**.
`null` or `{ "type": "rect" }` = rectangle (2D) or square ends (1D). Lengths in mm.

| `type` | Fields | Outline |
|---|---|---|
| `rect` | – | Rectangle |
| `triangle` | `apex` (0…1) | Base along the bottom edge, apex at `apex × length` from the left; 0 or 1 = right triangle |
| `trapezoid` | `top`, `offset` | Bottom edge = length; top edge of length `top` starting `offset` from the left |
| `parallelogram` | `offset` | Top edge from `offset` to length, bottom edge from 0 to length − `offset` |
| `circle` | – | Circle (length = width = diameter) |
| `ellipse` | – | Ellipse filling the box |
| `polygon` | `sides` (3…64) | Regular polygon with a flat bottom edge, scaled to the box |
| `arch` | `rise` | Rectangle with a circular arch on top; `rise` ≤ length/2 (= semicircle) and ≤ width |
| `lshape` | `cutLength`, `cutWidth` | Rectangle with a `cutLength × cutWidth` notch removed at the top-right corner |
| `custom` | `points` [[x, y], …] | Any simple polygon (≥ 3 points, no self-crossing), fitted to the box |
| `miter` | `left`, `right` (degrees) | **1D only.** End-cut angles between the cut and the bar axis; 90 = square. Below 90 the top edge is longer at that end. `length` is the long point. Needs the material's `profileHeight`. |

Curves are approximated by polygons that contain the true curve (48 segments for a full circle); areas are exact.

### Placements of shaped parts (`plans[].patterns[].placements[]`)

* `angle` – turn clockwise in degrees: 0, 90, 180 or 270. Missing = 90 when `rotated`, else 0. `len`/`wid` are the
  turned bounding box. 180° is always allowed (it keeps the grain direction); 90°/270° only when the part may rotate.
* `blank` – straight-cut methods (saw, glass, shear): id of the rectangular blank the part is cut from. Two parts with
  the same `blank` in one pattern are a head-to-tail pair (the second turned 180°) sharing one slanted cut.
* `flip` – 1D: the mitred part is turned over (its ends swap), so parallel neighbouring mitres share one cut.
  `x` is where the part's extent starts and `len` its full extent along the bar.
* Cut records of mitred bars: `x1` = position on the top edge, `x2` = on the bottom edge, `y1` = 0, `y2` = 1.
* `patterns[].scrapByDifference` = true when the pattern holds shaped parts: scrap is the usable stock minus finished
  parts minus reusable remnants (kerf included), process loss is the edge trim.
* CNC (`cuttingMethod: "cnc"`) patterns have no cut sequence; `cutCount` = one contour per part plus 4 trim cuts when trim > 0.

### Import columns (CSV / Excel, desktop)

`Shape` holds the type (aliases: rectangle, right triangle, isosceles, trapezium, disc, oval, hexagon, octagon, arched,
l-shape, mitre) and `Shape params` the fields as `key=value` pairs, e.g. `top=600; offset=300`, `sides=8`, `rise=250`,
`cut_length=200 cut_width=150`, `left=45 right=45` (or just `45/45`), or for `custom` the point list `0,0 500,0 250,400`.
