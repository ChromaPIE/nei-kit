package cr.chromapie.neikit.preparation;

public enum PullPriority {
    PREPARATION_FIRST(0x6A9ED1), PLAYER_FIRST(0x979CA3), PLAYER_ONLY(0xC9726D);

    final int color;

    PullPriority(int color) {
        this.color = color;
    }

    public PullPriority next() {
        PullPriority[] choices = values();
        return choices[(ordinal() + 1) % choices.length];
    }
}
