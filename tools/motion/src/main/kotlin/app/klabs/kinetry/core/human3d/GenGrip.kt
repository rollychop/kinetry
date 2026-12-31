package app.klabs.kinetry.core.human3d

/** The generator's grip set-up from a body frame (the app takes the hand profiles from the baked move). */
fun BodyDeformer.prepareGrip(frame: BodyFrame) = prepareGrip(frame.handL, frame.handR)
