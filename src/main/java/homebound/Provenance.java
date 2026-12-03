package homebound;

/**
 * Authorship and copyright for HOMEBOUND.
 *
 * <p>Created by Yang Torres Aguilera as coursework for CGS 1060. See LICENSE.txt.
 * Printed by {@code java -jar Homebound.jar --version}.
 */
public final class Provenance {

    public static final String TITLE = "HOMEBOUND";
    public static final String AUTHOR = "Yang Torres Aguilera";
    public static final String COPYRIGHT = "Copyright (c) 2026 Yang Torres Aguilera. All rights reserved.";
    public static final String COURSE = "CGS 1060";

    /** Public build signature: identifies this work as the author's original. */
    public static final String SIGNATURE = "HB-daad85aa-5352-4993-a02f-f62c5cd085d2";

    public static String banner() {
        return TITLE + " - by " + AUTHOR + " - " + COURSE + "\n"
                + COPYRIGHT + "\n"
                + "signature " + SIGNATURE;
    }

    private Provenance() { }
}
