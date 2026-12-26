package pano;

/** Échec d'assemblage, avec un message destiné à l'utilisateur. */
class StitchException extends Exception {
    StitchException(String message) {
        super(message);
    }
}
