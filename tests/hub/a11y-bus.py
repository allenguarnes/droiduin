# Stand-in for at-spi-bus-launcher on a private D-Bus session (tests/hub/smoke.sh): owns
# org.a11y.Bus, answers GetAddress with argv[1] (a private AT-SPI bus) and reports
# accessibility as enabled, so GPUI builds its accessibility tree. Nothing is persisted:
# the real launcher would write IsEnabled to the user's gsettings.
import sys

from gi.repository import Gio, GLib

XML = """<node>
<interface name="org.a11y.Bus">
  <method name="GetAddress"><arg type="s" direction="out"/></method>
</interface>
<interface name="org.a11y.Status">
  <property name="IsEnabled" type="b" access="read"/>
  <property name="ScreenReaderEnabled" type="b" access="read"/>
</interface>
</node>"""

address = sys.argv[1]
interfaces = Gio.DBusNodeInfo.new_for_xml(XML).interfaces


def call(conn, sender, path, iface, method, params, invocation):
    invocation.return_value(GLib.Variant("(s)", (address,)))


def get(conn, sender, path, iface, prop):
    return GLib.Variant("b", True)


def acquired(conn, name):
    for interface in interfaces:
        conn.register_object("/org/a11y/bus", interface, call, get, None)
    print("a11y-bus: ready", flush=True)


Gio.bus_own_name(Gio.BusType.SESSION, "org.a11y.Bus", 0, acquired, None, None)
GLib.MainLoop().run()
