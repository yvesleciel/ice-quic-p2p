package org.utech;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.utech.signaling.SignalingServer;

public class SignalingServerMain {

    private static final Logger log = LoggerFactory.getLogger(SignalingServerMain.class);

    public static void main(String[] args) throws InterruptedException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8765;
        SignalingServer server = new SignalingServer(port);
        server.start();
        log.info("Signaling server listening on ws://localhost:{}", port);
        log.info("Stop with Ctrl+C");
        Thread.currentThread().join();
    }
}
