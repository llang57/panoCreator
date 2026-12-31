package pano;

/** Échec d'assemblage, avec un message destiné à l'utilisateur. */
class StitchException extends Exception {
    /** Le message est affiché tel quel : il doit être traduit et sans vocabulaire technique. */
    StitchException(String message) {
        super(message);
    }
}
