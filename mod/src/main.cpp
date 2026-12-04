// Sayo Button v1.1 — Geode v6 mod for Geometry Dash 2.2091 (Android)
//
// The Sayo Bridge app sends one byte per event to 127.0.0.1:<port> over UDP:
//   'D' = button pressed   'U' = button released   'H' = button connected
// This mod receives those bytes and presses/releases jump in the game.
//
// v1.1 adds on-screen debug messages (setting "Debug messages"):
//   - in the main menu: whether the mod is listening on the port
//   - for every press: whether it arrived, and whether a level was found

#include <Geode/Geode.hpp>
#include <Geode/modify/MenuLayer.hpp>

#include <arpa/inet.h>
#include <netinet/in.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <unistd.h>

#include <atomic>
#include <string>
#include <thread>

using namespace geode::prelude;

namespace {

// 0 = starting, 1 = listening, 2 = error
std::atomic<int> g_listenState{0};
std::atomic<int> g_port{0};
std::atomic<int> g_packets{0};
bool g_held = false;          // main thread only
bool g_shownStartup = false;  // main thread only

bool debugOn() {
    return Mod::get()->getSettingValue<bool>("debug-messages");
}

void toast(std::string const& text, NotificationIcon icon = NotificationIcon::Info) {
    Notification::create(text, icon, 1.2f)->show();
}

// The layer that should receive the input, or nullptr when not playing.
GJBaseGameLayer* playingLayer() {
    if (auto pl = PlayLayer::get()) {
        if (pl->m_isPaused || pl->m_hasCompletedLevel) return nullptr;
        return pl;
    }
    if (auto ed = LevelEditorLayer::get()) {
        if (ed->m_playbackMode == PlaybackMode::Playing) return ed;
    }
    return nullptr;
}

void applyButton(bool down) {
    g_packets++;
    GJBaseGameLayer* layer = nullptr;

    if (down) {
        layer = playingLayer();
        if (layer) {
            g_held = true;
            layer->handleButton(true, 1, true);
        }
    } else {
        // Always deliver the release so jump never gets stuck.
        layer = PlayLayer::get();
        if (!layer) layer = LevelEditorLayer::get();
        if (layer && g_held) layer->handleButton(false, 1, true);
        g_held = false;
    }

    if (debugOn() && down) {
        if (layer) toast("Sayo: press received -> JUMP", NotificationIcon::Success);
        else toast("Sayo: press received, but no level is playing", NotificationIcon::Warning);
    }
}

void announceConnected() {
    if (!Mod::get()->getSettingValue<bool>("show-notifications")) return;
    toast("Sayo button connected", NotificationIcon::Success);
}

void listenerThread(int port) {
    int sock = socket(AF_INET, SOCK_DGRAM, 0);
    if (sock < 0) {
        log::error("Sayo Button: could not create socket");
        g_listenState = 2;
        return;
    }

    int reuse = 1;
    setsockopt(sock, SOL_SOCKET, SO_REUSEADDR, &reuse, sizeof(reuse));

    timeval tv{};
    tv.tv_sec = 0;
    tv.tv_usec = 500 * 1000;
    setsockopt(sock, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));

    sockaddr_in addr{};
    addr.sin_family = AF_INET;
    addr.sin_port = htons(static_cast<uint16_t>(port));
    addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);

    if (bind(sock, reinterpret_cast<sockaddr*>(&addr), sizeof(addr)) < 0) {
        log::error("Sayo Button: could not listen on port {}", port);
        g_listenState = 2;
        close(sock);
        return;
    }
    log::info("Sayo Button: listening on 127.0.0.1:{}", port);
    g_listenState = 1;

    char buf[64];
    while (true) {
        ssize_t n = recv(sock, buf, sizeof(buf), 0);
        if (n <= 0) continue;
        for (ssize_t i = 0; i < n; ++i) {
            switch (buf[i]) {
                case 'D': queueInMainThread([] { applyButton(true); }); break;
                case 'U': queueInMainThread([] { applyButton(false); }); break;
                case 'H': queueInMainThread([] { announceConnected(); }); break;
                default: break;
            }
        }
    }
}

} // namespace

// Show the listening status once, when the main menu appears.
class $modify(SayoMenuLayer, MenuLayer) {
    bool init() {
        if (!MenuLayer::init()) return false;
        if (!g_shownStartup && debugOn()) {
            g_shownStartup = true;
            int port = g_port.load();
            int st = g_listenState.load();
            if (st == 1) {
                toast("Sayo Button: listening on port " + std::to_string(port), NotificationIcon::Success);
            } else if (st == 2) {
                toast("Sayo Button ERROR: cannot open port " + std::to_string(port), NotificationIcon::Error);
            } else {
                toast("Sayo Button: still starting...", NotificationIcon::Warning);
            }
        }
        return true;
    }
};

$on_mod(Loaded) {
    int port = static_cast<int>(Mod::get()->getSettingValue<int64_t>("port"));
    g_port = port;
    std::thread(listenerThread, port).detach();
}
