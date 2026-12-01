package app.liftodroid.health

import androidx.health.connect.client.records.ExerciseSegment

/**
 * Liftosaur exercise → Health Connect segment type. Health Connect knows ~40 gym movements; anything else is a
 * generic weightlifting segment, which every app that reads strength sessions understands.
 * Matched on the Liftosaur exercise id (camelCase, e.g. "benchPress", "latPulldown") and its display name.
 */
object SegmentMapping {

    fun segmentFor(exerciseId: String, name: String, equipment: String?): Int {
        val k = (exerciseId + " " + name).lowercase().replace(Regex("[^a-z ]"), "").replace(" ", "")
        val dumbbell = equipment?.lowercase()?.contains("dumbbell") == true || k.contains("dumbbell")
        val barbell = equipment?.lowercase()?.contains("barbell") == true || k.contains("barbell")
        return when {
            k.contains("deadlift") || k.contains("rdl") -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_DEADLIFT
            k.contains("legpress") -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_LEG_PRESS
            k.contains("legcurl") || k.contains("hamstringcurl") -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_LEG_CURL
            k.contains("legextension") -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_LEG_EXTENSION
            k.contains("legraise") || k.contains("kneeraise") -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_LEG_RAISE
            k.contains("lunge") || k.contains("splitsquat") || k.contains("stepup") -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_LUNGE
            k.contains("squat") -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_SQUAT
            k.contains("hipthrust") || k.contains("glutebridge") -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_HIP_THRUST
            k.contains("benchpress") || k.contains("inclinebench") || k.contains("declinebench") || k.contains("floorpress") ->
                ExerciseSegment.EXERCISE_SEGMENT_TYPE_BENCH_PRESS
            k.contains("overheadpress") || k.contains("shoulderpress") || k.contains("militarypress") || k.contains("pushpress") ||
                k.contains("arnoldpress") ->
                if (barbell) ExerciseSegment.EXERCISE_SEGMENT_TYPE_BARBELL_SHOULDER_PRESS else ExerciseSegment.EXERCISE_SEGMENT_TYPE_SHOULDER_PRESS
            k.contains("lateralraise") -> if (dumbbell) ExerciseSegment.EXERCISE_SEGMENT_TYPE_DUMBBELL_LATERAL_RAISE else ExerciseSegment.EXERCISE_SEGMENT_TYPE_LATERAL_RAISE
            k.contains("frontraise") -> if (dumbbell) ExerciseSegment.EXERCISE_SEGMENT_TYPE_DUMBBELL_FRONT_RAISE else ExerciseSegment.EXERCISE_SEGMENT_TYPE_FRONT_RAISE
            k.contains("triceps") || k.contains("tricep") || k.contains("skullcrusher") ->
                if (dumbbell) ExerciseSegment.EXERCISE_SEGMENT_TYPE_DUMBBELL_TRICEPS_EXTENSION_TWO_ARM
                else ExerciseSegment.EXERCISE_SEGMENT_TYPE_DOUBLE_ARM_TRICEPS_EXTENSION
            k.contains("curl") -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_ARM_CURL
            k.contains("pulldown") -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_LAT_PULL_DOWN
            k.contains("pullup") || k.contains("chinup") -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_PULL_UP
            k.contains("row") && dumbbell -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_DUMBBELL_ROW
            k.contains("backextension") || k.contains("hyperextension") -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_BACK_EXTENSION
            k.contains("kettlebellswing") || k.contains("kbswing") -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_KETTLEBELL_SWING
            k.contains("plank") -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_PLANK
            k.contains("crunch") -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_CRUNCH
            k.contains("situp") -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_SIT_UP
            k.contains("burpee") -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_BURPEE
            k.contains("jumpingjack") -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_JUMPING_JACK
            k.contains("mountainclimber") -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_MOUNTAIN_CLIMBER
            k.contains("russiantwist") || k.contains("woodchop") -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_UPPER_TWIST
            k.contains("ballslam") -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_BALL_SLAM
            else -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_WEIGHTLIFTING
        }
    }
}
