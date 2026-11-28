package il.ac.braude.parking.server;

import il.ac.braude.ocsfplus.protocol.MessageEnvelope;
import il.ac.braude.ocsfplus.server.EnhancedServer;
import il.ac.braude.parking.common.MessageType;
import il.ac.braude.parking.common.ParkingSpotDTO;
import il.ac.braude.parking.common.ReleaseSpotRequest;
import il.ac.braude.parking.common.ReserveSpotRequest;
import ocsf.server.ConnectionToClient;

import java.util.List;
import java.util.Optional;

/**
 * Smart Campus Parking Server built on top of the standalone braude-ocsf-plus framework.
 * Handles client requests and uses ParkingSpotRepository to access parking data.
 */
public class SmartCampusServer extends EnhancedServer {

    public static final int DEFAULT_PORT = 5555;

    private final ParkingSpotRepository repository;

    public SmartCampusServer(int port, ParkingSpotRepository repository) {
        super(port);
        this.repository = repository;
        registerHandlers();
    }

    private void registerHandlers() {
        registerHandler(MessageType.SUBSCRIBE_ZONE, this::handleSubscribeZone);
        registerHandler(MessageType.RESERVE_SPOT, this::handleReserveSpot);
        registerHandler(MessageType.RELEASE_SPOT, this::handleReleaseSpot);
    }

    /**
     * Adds the client to the requested zone group and returns the current
     * parking spots in that zone.
     */
    private MessageEnvelope handleSubscribeZone(
            MessageEnvelope request,
            ConnectionToClient client
    ) throws Exception {
        String zoneName = request.payloadAs(String.class);
        getSessionManager().joinGroup(zoneName, client);

        List<ParkingSpotDTO> spots = repository.findByZone(zoneName);
        return MessageEnvelope.ok(
                request,
                MessageEnvelope.serializableList(spots)
        );
    }

    /**
     * Reserves a spot using the version supplied by the client.
     * If the reservation succeeds, subscribed clients receive a live update.
     * If the spot is unavailable or its version changed, the request conflicts.
     */
    private MessageEnvelope handleReserveSpot(
            MessageEnvelope request,
            ConnectionToClient client
    ) throws Exception {
        ReserveSpotRequest reserveRequest =
                request.payloadAs(ReserveSpotRequest.class);

        Optional<ParkingSpotDTO> reserved = repository.reserveSpot(
                reserveRequest.spotId(),
                reserveRequest.studentId(),
                reserveRequest.expectedVersion()
        );

        if (reserved.isEmpty()) {
            return MessageEnvelope.conflict(
                    request,
                    "Spot already reserved or version mismatch"
            );
        }

        ParkingSpotDTO updated = reserved.get();

        getSessionManager().sendToGroup(
                updated.zoneName(),
                MessageEnvelope.push(MessageType.SPOT_UPDATED, updated)
        );

        return MessageEnvelope.ok(request, updated);
    }

    /**
     * Releases a spot only if it is currently reserved by the requesting student.
     * If successful, subscribed clients receive a live update.
     */
    private MessageEnvelope handleReleaseSpot(
            MessageEnvelope request,
            ConnectionToClient client
    ) throws Exception {
        ReleaseSpotRequest releaseRequest =
                request.payloadAs(ReleaseSpotRequest.class);

        Optional<ParkingSpotDTO> released = repository.releaseSpot(
                releaseRequest.spotId(),
                releaseRequest.studentId()
        );

        if (released.isEmpty()) {
            return MessageEnvelope.notFound(
                    request,
                    "Spot not reserved by " + releaseRequest.studentId()
            );
        }

        ParkingSpotDTO updated = released.get();

        getSessionManager().sendToGroup(
                updated.zoneName(),
                MessageEnvelope.push(MessageType.SPOT_UPDATED, updated)
        );

        return MessageEnvelope.ok(request, updated);
    }

    @Override
    protected void serverStarted() {
        System.out.println(
                "[SERVER] SmartCampusServer is listening on port " + getPort()
        );
    }

    @Override
    protected void serverStopped() {
        System.out.println("[SERVER] SmartCampusServer stopped listening.");
    }

    public static void main(String[] args) {
        int port = args.length > 0
                ? Integer.parseInt(args[0])
                : DEFAULT_PORT;

        ParkingSpotRepository repo = new JdbcParkingSpotRepository();

        try {
            int count = repo.findByZone("ZONE_A").size();
            System.out.println(
                    "[DB] Connected to MySQL successfully "
                            + "(ZONE_A spots loaded: " + count + ")"
            );
        } catch (Exception ex) {
            System.err.println(
                    "[DB] ERROR: Could not connect to MySQL ("
                            + DatabaseConfig.getUrl() + ")"
            );
            System.err.println(
                    "[DB] Check that MySQL is running, sql/schema.sql was executed, "
                            + "and DatabaseConfig password is correct."
            );
            System.err.println("[DB] Details: " + ex.getMessage());
            return;
        }

        SmartCampusServer server = new SmartCampusServer(port, repo);

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                server.close();
            } catch (Exception ignored) {
                // The server is already closing or has stopped.
            }
        }));

        try {
            server.listen();
        } catch (Exception ex) {
            System.err.println(
                    "[SERVER] Failed to start on port " + port + ": "
                            + ex.getMessage()
            );
            System.err.println(
                    "[SERVER] Tip: If the port is already in use, stop any "
                            + "previous server run."
            );
        }
    }
}