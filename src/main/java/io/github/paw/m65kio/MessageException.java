package io.github.paw.m65kio;

import java.io.IOException;

/** An error whose message is meant for the user as it is (Bridge's MESSAGE code). */
class MessageException extends IOException {
  private static final long serialVersionUID = 1L;

  MessageException(String message) {
    super(message);
  }
}
