/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.policy;

import com.simfone.mdm.odoo.Rules;

import java.util.HashSet;
import java.util.Set;

/**
 * Refuses a rule set that would leave the phone open by mistake; it then keeps the rules it has.
 *
 * Refused: a set with nothing in it, and one that drops at least half of the restrictions or of the hidden and
 * suspended apps at once, except when service is resumed after a suspension. {@code intentional_relax}, set by staff in Odoo, allows both. It never touches the
 * fixed rules in {@link PolicyEnforcer}.
 */
public final class ConfigSanity {
    private ConfigSanity() {
    }

    /**
     * @param current the rules in force, or null for a phone without any
     * @return null when acceptable, otherwise a short code
     */
    public static String check(Rules current, Rules next) {
        if (next.intentionalRelax) return null;
        if (next.restrictions.isEmpty() && next.apps.isEmpty() && locked(next).isEmpty()) return "empty_rules";
        if (current == null) return null;
        // Resuming a suspended phone gives many apps back at once, and is meant to
        if (current.suspended && !next.suspended) return null;
        if (droppedMost(current.restrictions, next.restrictions)) return "too_many_restrictions_removed";
        if (droppedMost(locked(current), locked(next))) return "too_many_apps_unlocked";
        return null;
    }

    private static Set<String> locked(Rules r) {
        Set<String> s = new HashSet<>(r.hidden);
        s.addAll(r.suspendedPackages);
        return s;
    }

    private static boolean droppedMost(Set<String> current, Set<String> next) {
        if (current.size() < 2) return false;
        int dropped = 0;
        for (String s : current) if (!next.contains(s)) dropped++;
        return dropped * 2 >= current.size();
    }
}
