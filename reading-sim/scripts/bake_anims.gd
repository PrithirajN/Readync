## Build step (headless): pulls the animations out of the two Universal Animation Library files
## into one small library, so the phone never loads the big .glb scenes (which stall the mobile
## renderer). godot --headless --path . -s res://scripts/bake_anims.gd
extends SceneTree

func _init() -> void:
	var lib := Avatar.build_library()
	DirAccess.make_dir_recursive_absolute("res://assets/anim")
	var err := ResourceSaver.save(lib, Avatar.BAKED, ResourceSaver.FLAG_COMPRESS)
	print("baked ", lib.get_animation_list().size(), " animations: ", err)
	quit()
