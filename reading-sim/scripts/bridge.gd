## Talks to Readync through the "ReadyncSim" plugin (SimBridge.kt). On a desktop (dev) it falls
## back to res://dev/data.json and a settings file, so the sim runs on its own for testing.
class_name Bridge
extends RefCounted

static var _p: Object = null
static var _checked := false
static var _store := {}

static func plugin() -> Object:
	if not _checked:
		_checked = true
		if Engine.has_singleton("ReadyncSim"): _p = Engine.get_singleton("ReadyncSim")
	return _p

static func on_phone() -> bool: return plugin() != null

## Books, goal and streak, written by SimData.kt just before the sim opens.
static func data() -> Dictionary:
	var path := "res://dev/data.json"
	if plugin(): path = plugin().call("dataPath")
	var f := FileAccess.open(path, FileAccess.READ)
	if f == null: return {"books": []}
	var d = JSON.parse_string(f.get_as_text())
	return d if d is Dictionary else {"books": []}

static func remember(key: String, value: String) -> void:
	if plugin(): plugin().call("remember", key, value); return
	_load_store(); _store[key] = value
	var f := FileAccess.open("user://sim-store.json", FileAccess.WRITE)
	if f: f.store_string(JSON.stringify(_store))

static func recall(key: String) -> String:
	if plugin(): return String(plugin().call("recall", key))
	_load_store()
	return String(_store.get(key, ""))

static func _load_store() -> void:
	if not _store.is_empty(): return
	var f := FileAccess.open("user://sim-store.json", FileAccess.READ)
	if f:
		var d = JSON.parse_string(f.get_as_text())
		if d is Dictionary: _store = d

static func haptic(kind := "tick") -> void:
	if plugin(): plugin().call("haptic", kind)

static func open_book(id: String) -> void:
	if plugin(): plugin().call("openBook", id)
	else: print("open book ", id)

static func log_session(id: String, minutes: int, start_page: int, end_page: int) -> void:
	if plugin(): plugin().call("logSession", id, minutes, start_page, end_page)
	else: print("log ", id, " ", minutes, " min")

static func add_book() -> void:
	if plugin(): plugin().call("addBook")
	else: print("add book")

static func close() -> void:
	if plugin(): plugin().call("close")
	else: Engine.get_main_loop().quit()

static func now_ms() -> int:
	return int(Time.get_unix_time_from_system() * 1000.0)
