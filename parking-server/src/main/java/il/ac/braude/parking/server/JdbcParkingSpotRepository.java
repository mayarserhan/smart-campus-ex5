package il.ac.braude.parking.server;

import il.ac.braude.parking.common.ParkingSpotDTO;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * JDBC implementation of ParkingSpotRepository over MySQL.
 * This class reads and updates parking spot records in the database.
 */
public class JdbcParkingSpotRepository implements ParkingSpotRepository {

    private Connection getConnection() throws SQLException {
        return DriverManager.getConnection(
                DatabaseConfig.getUrl(),
                DatabaseConfig.getUser(),
                DatabaseConfig.getPassword()
        );
    }

    @Override
    public List<ParkingSpotDTO> findByZone(String zoneName) throws SQLException {
        String sql = "SELECT spot_id, zone_name, status, reserved_by, version "
                + "FROM parking_spots WHERE zone_name = ? ORDER BY spot_id";

        List<ParkingSpotDTO> spots = new ArrayList<>();

        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {

            ps.setString(1, zoneName);

            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    spots.add(mapRow(rs));
                }
            }
        }

        return spots;
    }

    @Override
    public Optional<ParkingSpotDTO> findById(String spotId) throws SQLException {
        String sql = "SELECT spot_id, zone_name, status, reserved_by, version "
                + "FROM parking_spots WHERE spot_id = ?";

        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {

            ps.setString(1, spotId);

            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return Optional.of(mapRow(rs));
                }
            }
        }

        return Optional.empty();
    }

    /**
     * Atomically reserves a spot using optimistic locking.
     *
     * The update succeeds only when the spot is still AVAILABLE and its
     * database version equals the version received from the client. The
     * database checks these conditions as part of the same UPDATE statement,
     * so concurrent requests using the same version cannot both succeed.
     *
     * When one row is updated, the latest spot record is returned.
     * When no row is updated, the spot is unavailable or the version is stale.
     */
    @Override
    public Optional<ParkingSpotDTO> reserveSpot(
            String spotId,
            String studentId,
            int expectedVersion
    ) throws SQLException {
        String sql = "UPDATE parking_spots "
                + "SET status = 'RESERVED', reserved_by = ?, version = version + 1 "
                + "WHERE spot_id = ? AND status = 'AVAILABLE' AND version = ?";

        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {

            ps.setString(1, studentId);
            ps.setString(2, spotId);
            ps.setInt(3, expectedVersion);

            int updatedRows = ps.executeUpdate();

            if (updatedRows == 1) {
                return findById(spotId);
            }
        }

        return Optional.empty();
    }

    /**
     * Releases a spot only when it is reserved by the given student.
     * A successful release changes the status to AVAILABLE and increments
     * the version so clients can detect that the spot has changed.
     */
    @Override
    public Optional<ParkingSpotDTO> releaseSpot(
            String spotId,
            String studentId
    ) throws SQLException {
        String sql = "UPDATE parking_spots "
                + "SET status = 'AVAILABLE', reserved_by = NULL, version = version + 1 "
                + "WHERE spot_id = ? AND status = 'RESERVED' AND reserved_by = ?";

        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {

            ps.setString(1, spotId);
            ps.setString(2, studentId);

            int updatedRows = ps.executeUpdate();

            if (updatedRows == 1) {
                return findById(spotId);
            }
        }

        return Optional.empty();
    }

    /**
     * Resets every parking spot to its initial state.
     * Used by the integration tests to start each test from a clean state.
     */
    @Override
    public void resetAllSpotsForTesting() throws SQLException {
        String sql = "UPDATE parking_spots "
                + "SET status = 'AVAILABLE', reserved_by = NULL, version = 1";

        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.executeUpdate();
        }
    }

    /**
     * Converts the current database row into a ParkingSpotDTO.
     */
    private ParkingSpotDTO mapRow(ResultSet rs) throws SQLException {
        return new ParkingSpotDTO(
                rs.getString("spot_id"),
                rs.getString("zone_name"),
                rs.getString("status"),
                rs.getString("reserved_by"),
                rs.getInt("version")
        );
    }
}