package dev.outreach;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.util.EnumMap;
import java.util.EnumSet;

// Global authority and channel grants have separate lifetimes. Vendor day-only
// evidence has no within-day sequence. A denial wins its whole UTC day.
final class OutreachConsent {
    private LocalDate denial;
    private LocalDate confirmation;
    private LocalDate channelDay;
    private String restriction;
    private boolean v1Permission;
    private final EnumMap<Golden.Channel,LocalDate> channelDenials = new EnumMap<>(Golden.Channel.class);
    private final EnumSet<Golden.Channel> grants = EnumSet.noneOf(Golden.Channel.class);

    void observe(LocalDate day, JsonNode snapshot) {
        if (snapshot.has("contact_prefs")) {
            var prefs = snapshot.get("contact_prefs");
            if (!day.equals(channelDay)) {
                channelDay = day;
                grants.addAll(EnumSet.allOf(Golden.Channel.class));
            }
            grants.removeIf(c -> !prefs.path(c.name()).asBoolean(false));
            if (prefs.path("do_not_contact").asBoolean(true)) deny(day,"opted_out");
            else v1Permission = true;
        } else {
            String state = snapshot.path("outreach_status").asText();
            if ("opted_in".equals(state)) {
                confirmation = day;
            } else if (!state.isEmpty()) {
                deny(day,state);
            }
        }
    }

    void deny(LocalDate day, String kind) {
        if ("phone".equals(kind) || "sms".equals(kind)) {
            // A rejected denial can predate the first valid snapshot. Keep
            // its clock independently of grants and the v2 fallback.
            channelDenials.merge(Golden.Channel.valueOf(kind),day,
                    (prior,next) -> prior.isAfter(next) ? prior : next);
            return;
        }
        if (denial == null || day.isAfter(denial) || (day.equals(denial) && "opted_out".equals(kind))) {
            denial = day;
            restriction = kind;
        }
    }

    boolean blocked() {
        if (denial != null) return confirmation == null || !confirmation.isAfter(denial);
        return !v1Permission && confirmation == null;
    }

    String state() {
        if (!blocked()) return "opted_in";
        return restriction == null ? "unknown" : restriction;
    }

    boolean authorized(Golden.Channel channel) {
        LocalDate denied = channelDenials.get(channel);
        if (denied != null && (channelDay == null || !channelDay.isAfter(denied))) return false;
        if (channelDay == null) return channel == Golden.Channel.phone && confirmation != null;
        return grants.contains(channel);
    }
}
