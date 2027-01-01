package fr.kneaxy.apparition;

/** Added by LoginMixin to the connection of a joining player. */
public interface Joining {
    /** Sends a question that every client answers, so that neither side sees a silent connection. */
    void kneaxy$ask();

    /** True until the answer is here. The player cannot enter before: the game would not understand a late answer. */
    boolean kneaxy$asked();
}