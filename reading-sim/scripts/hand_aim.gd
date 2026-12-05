## After the arms' IK: turns each hand so its fingers point where they should (round the edges
## of a book), measured from the hand to its middle finger, so bone axes don't matter.
class_name HandAim
extends SkeletonModifier3D

var aim := {} # bone name -> direction in skeleton space

func _process_modification_with_delta(_dt: float) -> void:
	var sk := get_skeleton()
	if sk == null or aim.is_empty(): return
	for hand in aim:
		var h := sk.find_bone(hand)
		var f := sk.find_bone("middle_01_" + String(hand).right(1))
		if h < 0 or f < 0: continue
		var hg := sk.get_bone_global_pose(h)
		var fg := sk.get_bone_global_pose(f)
		var cur := (fg.origin - hg.origin).normalized()
		var want: Vector3 = (aim[hand] as Vector3).normalized()
		if cur.length() < 0.5 or want.length() < 0.5: continue
		var q := Quaternion(cur, want)
		hg.basis = Basis(q) * hg.basis
		sk.set_bone_global_pose(h, hg)
