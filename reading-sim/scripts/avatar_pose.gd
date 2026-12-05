## The layer over the animation: a younger head size, the build you chose, leaning back into a
## chair, tipping the head down to a book. Rotations are applied in the body's own space (around
## its left-right axis), so they don't depend on how each bone is oriented.
class_name AvatarPose
extends SkeletonModifier3D

var head_scale := 1.04
var build := 0 # 0 slim, 1 regular, 2 curvy, 3 strong
var lean := 0.0 # degrees back (sitting)
var nod := 0.0 # degrees the head and neck tip down
var _lean := 0.0
var _nod := 0.0

func _process_modification_with_delta(dt: float) -> void:
	var sk := get_skeleton()
	if sk == null: return
	_lean = lerpf(_lean, lean, minf(1.0, dt * 4.0))
	_nod = lerpf(_nod, nod, minf(1.0, dt * 4.0))
	var head := sk.find_bone("Head")
	if head >= 0: sk.set_bone_pose_scale(head, Vector3.ONE * head_scale)
	# The base bodies are drawn athletic; "Slim" and "Regular" thin the chest, arms and legs.
	var w: float = [0.86, 0.93, 1.0, 1.06][build]
	var limb: float = [0.8, 0.88, 0.97, 1.05][build]
	for b in ["spine_02", "spine_03"]:
		var i := sk.find_bone(b)
		if i >= 0: sk.set_bone_pose_scale(i, Vector3(w, 1.0, w))
	for sd in ["_l", "_r"]:
		for b in [["clavicle", 1.0 / w], ["upperarm", limb], ["lowerarm", 1.0], ["thigh", (limb + 1.0) / 2.0], ["calf", 1.0]]:
			var i := sk.find_bone(String(b[0]) + sd)
			if i >= 0: sk.set_bone_pose_scale(i, Vector3(float(b[1]), 1.0, float(b[1])))
	var hips := sk.find_bone("pelvis")
	if hips >= 0 and build == 2: sk.set_bone_pose_scale(hips, Vector3(1.08, 1, 1.05))
	var right := Vector3.RIGHT
	if absf(_lean) > 0.05:
		for b in [["spine_01", 0.35], ["spine_02", 0.35], ["spine_03", 0.3]]:
			_turn(sk, b[0], right, -deg_to_rad(_lean) * float(b[1]))
	if absf(_nod) > 0.05:
		_turn(sk, "neck_01", right, deg_to_rad(_nod) * 0.45)
		_turn(sk, "Head", right, deg_to_rad(_nod) * 0.55)

func _turn(sk: Skeleton3D, bone: String, axis: Vector3, angle: float) -> void:
	var i := sk.find_bone(bone)
	if i < 0: return
	var g := sk.get_bone_global_pose(i)
	g.basis = Basis(axis, angle) * g.basis
	sk.set_bone_global_pose(i, g)
