## First scene: loads a patch of scripts and shaders if one was pushed for testing
## (Android/data/<app>/files/sim-patch.pck), then the room. Without the file it just goes on.
extends Node

const PATCH := "/storage/emulated/0/Android/data/io.github.prithirajn.trackersync/files/sim-patch.pck"

func _ready() -> void:
	if OS.get_name() == "Android" and FileAccess.file_exists(PATCH):
		print("SIM patch ", ProjectSettings.load_resource_pack(PATCH, true))
	get_tree().change_scene_to_file.call_deferred("res://main.tscn")
