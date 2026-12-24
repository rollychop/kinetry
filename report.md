# Food photo model vision-v1

Model: TinyCLIP-ResNet-19M-Text-19M (LAION-400M), MIT (Microsoft, https://github.com/microsoft/Cream/blob/main/TinyCLIP/LICENSE).
Parity through MediaPipe ImageEmbedder on synthetic images (min / mean cosine vs PyTorch), on the set the
per-layer search used and on a held-out set from another seed it never saw:

- float: 1.0000 / 1.0000; held-out 1.0000 / 1.0000, 74,454,278 bytes
- dyn-int8-cf: 0.7438 / 0.9030; held-out 0.6926 / 0.9077, 19,283,326 bytes
- wo-int8-cf: 0.7648 / 0.9269; held-out 0.7493 / 0.9332, 19,312,294 bytes
- dyn-int8: 0.7438 / 0.9030; held-out 0.6926 / 0.9077, 19,283,326 bytes
- wo-int8: 0.7648 / 0.9269; held-out 0.7493 / 0.9332, 19,312,294 bytes
- mixed: 0.9895 / 0.9964; held-out 0.9899 / 0.9963, 22,629,974 bytes
- pinned: 0.9895 / 0.9964; held-out 0.9899 / 0.9963, 22,629,974 bytes

TinyCLIP logit scale 50.00 (the app's softmax assumes 100, T = 0.01).

Shipped: mixed.
Accuracy on food photos: not yet measured (Beta).
