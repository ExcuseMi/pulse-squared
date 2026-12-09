// The event's field "connected" is true on a connection, false when it ends.
on("WATCH_CONNECTION_CHANGED", (event) => {
  log(t(event.fields.connected === true ? "connected" : "disconnected"));
});
