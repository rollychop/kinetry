# 3D human M0 deformation checks (CI)

| Body | Verts | Tris | Deform joints | Twist joints | Height m | Max infl. | 4-weight prune err mm | Correctives KB (12 keys) | LOD0 tris | Pass LBS / M0a / app |
|---|---|---|---|---|---|---|---|---|---|---|
| gnm-f | 31750 | 63496 | 88 | 24 | 1.719 | 5 | 2.599 | 376 |  | False / False / True |
| gnm-m | 31750 | 63496 | 88 | 24 | 1.77 | 5 | 2.571 | 384 |  | False / False / True |

## Deformation checks (F)

| Check | Limit | gnm-f LBS | gnm-f M0a delta mush +contact | gnm-f app: shapes +contact |
|---|---|---|---|---|
| knee145_l (outer radius) | ≥ 0.85 | 0.31 ✗ | 0.09 ✗ | 0.93 |
| elbow145_l (outer radius) | ≥ 0.85 | 0.40 ✗ | 0.24 ✗ | 1.01 |
| pron90_l (section) | ≥ 0.85 | 0.96 | 0.94 | 0.96 |
| knee145_r (outer radius) | ≥ 0.85 | 0.30 ✗ | 0.12 ✗ | 0.95 |
| elbow145_r (outer radius) | ≥ 0.85 | 0.40 ✗ | 0.00 ✗ | 1.01 |
| pron90_r (section) | ≥ 0.85 | 0.96 | 0.94 | 0.96 |
| calf_thigh_l (mm) | ≤ 5 | 57.3 ✗ | 0.0 | 0.0 |
| hip_crease_l (mm) | ≤ 3 | 59.2 ✗ | 0.0 | 0.0 |
| armpit_l (mm) | ≤ 3 | 0.0 | 0.0 | 0.0 |
| calf_thigh_knee145_l (mm) | ≤ 5 | 59.0 ✗ | 0.0 | 0.0 |
| forearm_upperarm_elbow145_l (mm) | ≤ 5 | 35.3 ✗ | 0.0 | 0.0 |
| calf_thigh_r (mm) | ≤ 5 | 58.9 ✗ | 0.0 | 0.0 |
| hip_crease_r (mm) | ≤ 3 | 58.7 ✗ | 0.0 | 0.0 |
| armpit_r (mm) | ≤ 3 | 0.0 | 0.0 | 0.0 |
| calf_thigh_knee145_r (mm) | ≤ 5 | 59.7 ✗ | 0.0 | 0.0 |
| forearm_upperarm_elbow145_r (mm) | ≤ 5 | 38.0 ✗ | 0.0 | 0.0 |

## Deformation checks (M)

| Check | Limit | gnm-m LBS | gnm-m M0a delta mush +contact | gnm-m app: shapes +contact |
|---|---|---|---|---|
| knee145_l (outer radius) | ≥ 0.85 | 0.31 ✗ | 0.08 ✗ | 1.00 |
| elbow145_l (outer radius) | ≥ 0.85 | 0.39 ✗ | 0.26 ✗ | 0.98 |
| pron90_l (section) | ≥ 0.85 | 0.96 | 0.93 | 0.96 |
| knee145_r (outer radius) | ≥ 0.85 | 0.31 ✗ | 0.12 ✗ | 0.99 |
| elbow145_r (outer radius) | ≥ 0.85 | 0.39 ✗ | 0.30 ✗ | 0.98 |
| pron90_r (section) | ≥ 0.85 | 0.96 | 0.93 | 0.96 |
| calf_thigh_l (mm) | ≤ 5 | 50.4 ✗ | 0.0 | 0.0 |
| hip_crease_l (mm) | ≤ 3 | 58.8 ✗ | 0.0 | 0.0 |
| armpit_l (mm) | ≤ 3 | 0.0 | 0.0 | 0.0 |
| calf_thigh_knee145_l (mm) | ≤ 5 | 53.8 ✗ | 0.0 | 0.0 |
| forearm_upperarm_elbow145_l (mm) | ≤ 5 | 32.0 ✗ | 0.0 | 0.0 |
| calf_thigh_r (mm) | ≤ 5 | 53.9 ✗ | 0.0 | 0.0 |
| hip_crease_r (mm) | ≤ 3 | 58.8 ✗ | 0.0 | 0.0 |
| armpit_r (mm) | ≤ 3 | 0.0 | 58.6 ✗ | 0.0 |
| calf_thigh_knee145_r (mm) | ≤ 5 | 57.4 ✗ | 0.0 | 0.0 |
| forearm_upperarm_elbow145_r (mm) | ≤ 5 | 31.9 ✗ | 0.0 | 0.0 |
