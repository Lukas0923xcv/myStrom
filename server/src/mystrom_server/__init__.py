__version__ = "0.2.0"

# Announced in /api/v1/system so clients can offer matching UI only when the
# server supports it. Never remove an entry without a major version bump.
FEATURES = ("totals_all", "sun_schedules", "standby_rule", "offline_recovery")
