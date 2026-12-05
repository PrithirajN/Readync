## godot --headless --path . -s res://tools/patch.gd -- out.pck : packs every script and shader
## for testing on the phone. The exported game keeps its scripts compiled behind ".remap" files,
## so each script goes in under res://_p/ with a remap pointing the old path at it.
extends SceneTree
func _init():
	var out: String = OS.get_cmdline_user_args()[0]
	var p := PCKPacker.new(); p.pck_start(out)
	var tmp := "user://_remaps"
	DirAccess.make_dir_recursive_absolute(tmp)
	for f in DirAccess.get_files_at("res://scripts"):
		if not f.ends_with(".gd"): continue
		var src := "res://scripts/" + f
		# Without its class_name line (the name stays registered to the original path, which
		# now leads here).
		var lines := FileAccess.get_file_as_string(src).split("\n")
		var kept := PackedStringArray()
		for ln in lines: kept.append("" if ln.begins_with("class_name ") else ln)
		var w := FileAccess.open(tmp + "/" + f, FileAccess.WRITE); w.store_string("\n".join(kept)); w.close()
		p.add_file("res://_p/scripts/" + f, ProjectSettings.globalize_path(tmp + "/" + f))
		var r := FileAccess.open(tmp + "/" + f + ".remap", FileAccess.WRITE)
		r.store_string("[remap]\n\npath=\"res://_p/scripts/%s\"\n" % f); r.close()
		p.add_file(src + ".remap", ProjectSettings.globalize_path(tmp + "/" + f + ".remap"))
	for f in DirAccess.get_files_at("res://shaders"):
		p.add_file("res://shaders/" + f, ProjectSettings.globalize_path("res://shaders/" + f))
	p.flush(); print("patch ", out); quit()
