# Kinetry 3D human body data: attribution

Body, head and hands geometry, rig and skinning weights: **GNM Body v4.0 (preview) by Google**
(https://github.com/google/GNM, model https://huggingface.co/google/gnm-v4), licensed under the Apache License,
Version 2.0 (LICENSE-Apache-2.0.txt in this archive).

Modified by Kinetry: one identity sampled from a fixed seed (not a real person), skin only (teeth, gums and tongue
removed), decimated to two levels of detail, fingers merged into the hand bone, weights pruned to 4 per vertex,
corrective shapes baked (delta mush + contact flattening), converted to the Kinetry .kmesh format.
The exact pins (source commits, file SHA-256s) are in human3d-manifest.json of the same release.
