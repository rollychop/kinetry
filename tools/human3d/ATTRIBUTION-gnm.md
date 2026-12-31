# Kinetry 3D human body data: attribution

Body, head and hands geometry, rig and skinning weights: **GNM Body v4.0 (preview) by Google**
(https://github.com/google/GNM, model https://huggingface.co/google/gnm-v4), licensed under the Apache License,
Version 2.0 (LICENSE-Apache-2.0.txt in this archive).

Modified by Kinetry: one identity sampled from a fixed seed (not a real person), skin only (teeth, gums and tongue
removed), decimated to two levels of detail, fingers merged into the hand bone, weights pruned to 4 per vertex,
corrective shapes baked (dual-quaternion source in each joint's mid frame, plus a runtime contact step), converted
to the Kinetry .kmesh format.

Skin texture detail: high-pass of a MakeHuman system-assets skin (young_lightskinned_*_diffuse), CC0 1.0
(https://static.makehumancommunity.org/assets/assetpacks/makehuman_system_assets.html). Skin tone and clothes are
Kinetry's own.

Eyes, hair cards and brows (since human3d-v2), also from the MakeHuman system assets, CC0 1.0 (no attribution
required; credited with thanks): the high-poly eyeball and its eye map (iris re-coloured), hair "ponytail01"
(female) and "short02" (male) re-fitted to our heads and re-coloured, and the alpha of eyebrow "eyebrow010"
projected into our albedo. Studio lighting probe (studio-probe.kprb, a separate file of the release): made from Poly Haven
"studio_small_09", CC0 1.0 (https://polyhaven.com/a/studio_small_09).
The exact pins (source commits, file SHA-256s) are in human3d-manifest.json of the same release.

The print on the tops (since human3d-v6) is the Kinetry logo, the app's own mark, © Kitewise, all rights reserved. It
is not covered by the Apache License above or by any licence of the inputs, and may not be reused.
