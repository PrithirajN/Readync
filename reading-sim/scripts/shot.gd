## Dev only: renders a few frames, saves a screenshot, quits. Used headless with xvfb + lavapipe.
extends Node
var frames := 0
var out := ""
func _ready():
	out = OS.get_environment("SHOT")
	if out == "": queue_free()
func _process(_d):
	frames += 1
	if frames == int(OS.get_environment("SHOT_FRAMES") if OS.get_environment("SHOT_FRAMES") != "" else "40"):
		var js := OS.get_environment("SHOT_EVAL")
		var img := get_viewport().get_texture().get_image()
		img.save_png(out)
		print("SHOT saved ", out)
		OS.kill(OS.get_process_id())
