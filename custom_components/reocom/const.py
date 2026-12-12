"""Constants for Reocom."""

DOMAIN = "reocom"

CONF_NAME = "name"
CONF_HOST = "host"
CONF_PORT = "port"
CONF_USERNAME = "username"
CONF_PASSWORD = "password"
CONF_WEBHOOK_ID = "webhook_id"
CONF_CHANNEL = "channel"
CONF_APP_USERNAME = "app_username"  # the normal user whose details go to the phones; empty: the main user
CONF_APP_PASSWORD = "app_password"
CONF_SCAN_INTERVAL = "scan_interval"  # seconds between reads of the doorbell's settings
CONF_FRIGATE_URL = "frigate_url"  # optional: the app links the recording around a ring
CONF_FRIGATE_CAMERA = "frigate_camera"  # the camera's name in Frigate
CONF_RING_MODE = "ring_mode"  # how a ring reaches the phones: see RING_MODES
CONF_ANSWERED = "answered_sensor"  # optional: a sensor (e.g. a door contact) that turning on means "someone answered the door"
CONF_QUICK = "quick_options"  # up to MAX_QUICK shortcuts shown on the ringing and call screens
CONF_NOTIFY = "notify"  # notify service names of the phones to ring, from the options

DEFAULT_PORT = 80
MAX_QUICK = 3
QUICK_ICONS = ("gate", "light", "lock", "door", "reply", "bell", "power", "garage")
QUICK_TYPES = ("action", "reply")  # any Home Assistant action, or one of the doorbell's recorded replies
APP_MESSAGE_WINDOW = 120  # seconds a message from the app may differ from the clock
RING_ACTIVE = 180  # seconds after a ring that "answered" still counts for it
APP_NONCE_KEEP = 600  # seconds a message id is remembered, so a copy of a message does nothing
# A ring arrives as a notification to tap, as the app opened straight into the ringing screen, or both.
RING_MODES = ("notify", "open_app", "both")
DEFAULT_RING_MODE = "notify"
BAICHUAN_PORT = 9000  # what the app talks to the doorbell on
DEFAULT_CHANNEL = 0
DEFAULT_SCAN_INTERVAL = 60
MIN_SCAN_INTERVAL = 15

# How long the visitor and motion sensors stay on after the last event, in seconds.
VISITOR_HOLD = 10
MOTION_HOLD = 10

PLATFORMS = ["binary_sensor", "number", "select", "switch"]

EVENT_RING = "reocom_ring"
EVENT_ANSWERED = "reocom_answered"

# The app that a notification opens, and the activity that shows the call.
APP_PACKAGE = "app.reocom"
APP_ACTIVITY = "app.reocom/.CallActivity"

# Only these webhook events ring; motion and person detection never do.
RING_EVENTS = ("VISITOR", "TEST")

SNAPSHOT_DIR = "reocom"
