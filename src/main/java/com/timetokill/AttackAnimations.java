package com.timetokill;

import java.util.Set;

public final class AttackAnimations
{
    private static final Set<Integer> ATTACKS = Set.of(
            // Unarmed
            422, 423,

            // Common melee weapons
            386, 390, 401, 402, 406, 407,
            408, 428, 440, 451, 452,
            1658, 1659, 1665,
            7041, 7042, 7048,

            // Common ranged weapons
            426, 4230, 5061, 7552,

            // Common magic casting
            711, 1162, 1167
    );

    private AttackAnimations()
    {
    }

    public static boolean isAttack(int animation)
    {
        return ATTACKS.contains(animation);
    }
}