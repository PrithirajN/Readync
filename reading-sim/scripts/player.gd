## You: walk with the stick (walking pace, no running), look by dragging, pinch to zoom, sit or
## lie on things, carry a book in your hand, open it and read anywhere — sitting, lying, or on
## your feet. First person puts the camera at your own eyes (it follows your head, so sitting and
## lying look right); third person sits behind your shoulder, or in front when you're seated.
class_name Player
extends CharacterBody3D

signal state_changed

const WALK := 1.3 # m/s at full stick
const WALK_ANIM := 1.35 # the walk cycle's own pace at speed 1
var avatar: Avatar
var cam: Camera3D
var yaw := 0.0
var pitch := -0.12
var _yaw := 0.0 # smoothed
var _pitch := -0.12
var third := false
var fov := 68.0
var dist := 1.9 # third person distance
var move := Vector2.ZERO
var state := "walk" # walk, sit, lie
var seat_item := ""
var reading := false
var held_node: Node3D
var _held_ba: BoneAttachment3D
var _from := Transform3D()
var _blend := 1.0
var _target := Transform3D()
var _vel := Vector3.ZERO
var _cam_pos := Vector3.ZERO
var _busy := 0.0 # an action animation is playing (taking a book…)

func setup(look: Dictionary, camera: Camera3D) -> void:
	cam = camera
	collision_layer = 0
	collision_mask = 1 | 4
	var cs := CollisionShape3D.new(); var cap := CapsuleShape3D.new(); cap.radius = 0.3; cap.height = 1.6; cs.shape = cap; cs.position.y = 0.8
	add_child(cs)
	avatar = Avatar.new(); add_child(avatar)
	set_look(look)
	_yaw = yaw; _pitch = pitch

func set_look(look: Dictionary) -> void:
	var held := held_node
	if held: drop_book()
	avatar.build(look)
	_layers()
	if held: hold_book(held)
	_apply_pose()

func _layers() -> void:
	avatar.set_layers(2 if not third else 1 | 2)
	# Books in your hands are always seen, also with your own eyes.
	for n in [_book, held_node]:
		if n and is_instance_valid(n):
			for mi in Look._meshes(n): mi.layers = 1 | 2

func set_third(on: bool) -> void:
	third = on
	_layers()

## Eye position in the world, from the head itself.
func eye_pos() -> Vector3:
	var sk := avatar.skeleton
	if sk:
		var i := sk.find_bone("Head")
		var g := sk.global_transform * sk.get_bone_global_pose(i)
		var fwd := avatar.global_transform.basis.z.normalized()
		return g.origin + Vector3.UP * 0.09 * (avatar.height() / 1.75) + fwd * 0.05
	return global_position + Vector3.UP * avatar.height() * 0.94

func _physics_process(dt: float) -> void:
	_busy = maxf(0.0, _busy - dt)
	if _blend < 1.0:
		_blend = minf(1.0, _blend + dt * 1.6)
		global_transform = _from.interpolate_with(_target, smoothstep(0.0, 1.0, _blend))
	elif state == "walk":
		var fwd := Vector3(-sin(_yaw), 0, -cos(_yaw))
		var right := Vector3(cos(_yaw), 0, -sin(_yaw))
		var d := fwd * -move.y + right * move.x
		var amount := minf(d.length(), 1.0)
		var want := d.normalized() * WALK * amount if amount > 0.08 and _busy <= 0.0 else Vector3.ZERO
		# Ease in and out of steps rather than starting at full pace.
		_vel = _vel.lerp(want, minf(1.0, dt * (6.0 if want.length() > _vel.length() else 9.0)))
		velocity = _vel
		move_and_slide()
		position.y = 0.0
		var rv := get_real_velocity()
		var spd := Vector2(rv.x, rv.z).length() # what you actually moved (not into a wall)
		if spd > 0.06:
			var face := atan2(rv.x, rv.z)
			avatar.rotation.y = lerp_angle(avatar.rotation.y, face, minf(1.0, dt * 8.0))
			avatar.play("Walk", 0.25, clampf(spd / WALK_ANIM, 0.35, 1.1))
		elif _busy <= 0.0:
			if not third: avatar.rotation.y = lerp_angle(avatar.rotation.y, _yaw + PI, minf(1.0, dt * 5.0))
			avatar.play("Idle", 0.35)
	_hands()
	_camera(dt)

## Where the hands go: on a book you're reading, else wherever the animation puts them.
func _hands() -> void:
	if not reading:
		avatar.reach(Vector3.ZERO, Vector3.ZERO, 0.0)
		return
	# Hands at the book's outer edges, fingers round the back of the boards.
	var b := book_spot()
	if _book and is_instance_valid(_book) and _book.get_parent() == avatar:
		_book.transform = _book.transform.interpolate_with(b, 0.25)
		b = _book.transform
	var half := 0.14
	var x := Vector3.RIGHT # your left, in avatar space
	var under := -b.basis.y # behind the boards
	# Hands at the outer edges, fingers curling in behind the boards.
	avatar.reach(b.origin + x * half + under * 0.025, b.origin - x * half + under * 0.025, 1.0,
		-x + under * 0.5, x + under * 0.5)

## Where an open book sits in your hands (avatar space): in front of the chest, tilted to you.
func book_spot() -> Transform3D:
	var k := avatar.height() / 1.75
	var p: Vector3
	var tilt := 0.95
	match state:
		"sit": p = Vector3(0, 0.96, 0.24) * k; tilt = 0.7
		"lie": p = Vector3(0, 0.42, -0.62) * k; tilt = 2.55
		_:
			# In front of your chest wherever the animation puts it, a forearm's length out.
			var sk := avatar.skeleton
			var chest := Vector3(0, 1.3, 0) * k
			if sk:
				var i := sk.find_bone("spine_03")
				if i >= 0: chest = avatar.to_local(sk.global_transform * sk.get_bone_global_pose(i).origin)
			p = Vector3(0, chest.y - 0.14 * k, chest.z + 0.3 * k)
	# Pages face back up towards your eyes, the top edge away from you.
	return Transform3D(Basis(Vector3.RIGHT, -tilt) * Basis(Vector3.UP, PI), p)

func _camera(dt: float) -> void:
	if cam == null or not cam.current: return
	pitch = clampf(pitch, -1.35, 1.2)
	_yaw = lerp_angle(_yaw, yaw, minf(1.0, dt * 14.0))
	_pitch = lerpf(_pitch, pitch, minf(1.0, dt * 14.0))
	var look := Basis.from_euler(Vector3(_pitch, _yaw, 0))
	cam.fov = lerpf(cam.fov, fov, minf(1.0, dt * 10.0))
	var eye := eye_pos()
	if not third:
		cam.global_transform = Transform3D(look, eye)
		return
	var target := eye + Vector3(0, -0.12, 0)
	var back := look.z * dist + Vector3(0, 0.25, 0)
	if state != "walk":
		# Seated or lying: from in front and above, looking down over whatever's in front of you.
		back = (-look.z * Vector3(1, 0, 1)).normalized() * dist * 0.95 + Vector3(0, dist * 0.3 + (0.15 if state == "sit" else 0.7), 0)
	var space := get_world_3d().direct_space_state
	var q := PhysicsRayQueryParameters3D.create(target, target + back, 4 | 1)
	var hit := space.intersect_ray(q)
	var p := target + back
	if hit: p = hit.position - back.normalized() * 0.15
	_cam_pos = p if _cam_pos == Vector3.ZERO else _cam_pos.lerp(p, minf(1.0, dt * 10.0))
	cam.global_transform = Transform3D(Basis.looking_at(target - _cam_pos, Vector3.UP), _cam_pos)

## Pinch: closer or further (first person narrows the view; third person moves the camera).
func zoom(factor: float) -> void:
	if third: dist = clampf(dist / factor, 0.8, 3.8)
	else: fov = clampf(fov / factor, 38.0, 82.0)

## Sits (or lies) on a piece: at is the avatar root's resting place, lean how far to recline.
func sit(item: String, at: Transform3D, lie: bool, lean: float, face: float) -> void:
	seat_item = item
	collision_mask = 0
	_from = global_transform
	_target = at
	_blend = 0.0
	state = "lie" if lie else "sit"
	avatar.rotation.y = 0.0
	_vel = Vector3.ZERO
	if lie:
		avatar.hold("LayToIdle", 0.0)
	else:
		avatar.play("Sitting_Enter", 0.3)
		get_tree().create_timer(1.1).timeout.connect(func(): if state == "sit": avatar.play("Sitting_Idle", 0.4))
	avatar.pose.lean = lean
	yaw = face + PI; pitch = -0.15
	_apply_pose()
	state_changed.emit()

func stand(to: Vector3) -> void:
	if state == "walk": return
	if state == "sit": avatar.play("Sitting_Exit", 0.25)
	else: avatar.play("Idle", 0.5)
	var t := Transform3D(Basis(Vector3.UP, rotation.y), Vector3(to.x, 0, to.z))
	_from = global_transform; _target = t; _blend = 0.0
	state = "walk"; seat_item = ""
	avatar.pose.lean = 0.0
	collision_mask = 1 | 4
	_busy = 0.8
	_apply_pose()
	state_changed.emit()

func _apply_pose() -> void:
	if avatar.pose: avatar.pose.nod = (28.0 if state != "lie" else 10.0) if reading else 0.0

## Reaches out (taking or putting a book) — a short animation, standing still.
func reach_out() -> void:
	if state == "walk":
		avatar.play("Interact", 0.2, 1.4)
		_busy = 1.0

## A book in your right hand (carried), or open in both hands (reading).
func hold_book(n: Node3D) -> void:
	drop_book()
	held_node = n
	_hold(n)

func _hold(n: Node3D) -> void:
	if n.get_parent(): n.get_parent().remove_child(n)
	if reading:
		avatar.add_child(n)
		n.transform = book_spot()
		_held_ba = null
	else:
		_held_ba = avatar.hold_in("hand_r", n, Transform3D(Basis.from_euler(Vector3(0, 0, PI / 2)), Vector3(0.0, 0.08, 0.04)))
	for mi in Look._meshes(n): mi.layers = 1 | 2

var _book: Node3D
func set_reading(on: bool, open_book: Node3D) -> void:
	reading = on
	_book = open_book
	_apply_pose()
	if on:
		if held_node: held_node.visible = false
		if open_book:
			if open_book.get_parent(): open_book.get_parent().remove_child(open_book)
			avatar.add_child(open_book)
			open_book.transform = book_spot()
	elif held_node:
		held_node.visible = true

func drop_book() -> Node3D:
	var n := held_node
	held_node = null
	if n and n.get_parent(): n.get_parent().remove_child(n)
	if _held_ba and is_instance_valid(_held_ba): _held_ba.queue_free()
	_held_ba = null
	return n
