<?php
/**
 * Endpoint JSON protegido para sincronización de notificaciones en la app Android:
 * - Emisión de token de larga duración tras iniciar sesión en /alumnos (`?action=issue_token`)
 * - Consulta de nuevos registros y próximos cumpleaños en ventana de 0 a 3 días (`?action=sync`)
 */

declare(strict_types=1);

require_once __DIR__ . '/includes/bootstrap.php';

sendSecurityHeaders();
sendNoCacheHeaders();
header('Content-Type: application/json; charset=UTF-8');

/**
 * Envía respuesta JSON y finaliza la ejecución.
 *
 * @param array<string, mixed> $payload
 */
function sendJsonNotificationResponse(int $statusCode, array $payload): void
{
    http_response_code($statusCode);
    echo json_encode($payload, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES);
    exit;
}

/**
 * Calcula los días restantes hasta el próximo cumpleaños desde $today.
 */
function getDaysUntilBirthday(string $birthIso, DateTimeImmutable $today): ?int
{
    $birthDate = DateTimeImmutable::createFromFormat('!Y-m-d', trim($birthIso));
    if ($birthDate === false) {
        return null;
    }

    $month = (int) $birthDate->format('n');
    $day = (int) $birthDate->format('j');
    $year = (int) $today->format('Y');

    $buildOccurrence = static function (int $targetYear) use ($month, $day): DateTimeImmutable {
        $targetDay = ($month === 2 && $day === 29 && !checkdate(2, 29, $targetYear)) ? 28 : $day;
        return new DateTimeImmutable(sprintf('%04d-%02d-%02d', $targetYear, $month, $targetDay));
    };

    $nextBirthday = $buildOccurrence($year);
    if ($nextBirthday < $today) {
        $nextBirthday = $buildOccurrence($year + 1);
    }

    return (int) $today->diff($nextBirthday)->days;
}

if (($_SERVER['REQUEST_METHOD'] ?? 'GET') !== 'GET') {
    sendJsonNotificationResponse(405, [
        'ok'      => false,
        'message' => 'Método no permitido.',
    ]);
}

$action = (string) ($_GET['action'] ?? 'sync');

if ($action === 'issue_token') {
    if (!isAdminAuthenticated()) {
        $loggedOut = !empty($_SESSION['alumnos_logged_out']);
        unset($_SESSION['alumnos_logged_out']);
        sendJsonNotificationResponse(401, [
            'ok'            => false,
            'authenticated' => false,
            'logged_out'    => $loggedOut,
            'message'       => 'Sesión no autenticada.',
        ]);
    }

    $token = generateAppNotificationToken();
    if ($token === '') {
        sendJsonNotificationResponse(500, [
            'ok'            => false,
            'authenticated' => true,
            'message'       => 'No se pudo generar el token de notificaciones.',
        ]);
    }

    sendJsonNotificationResponse(200, [
        'ok'            => true,
        'authenticated' => true,
        'token'         => $token,
        'expires_in'    => 7776000,
    ]);
}

if ($action !== 'sync') {
    sendJsonNotificationResponse(400, [
        'ok'      => false,
        'message' => 'Acción no válida.',
    ]);
}

$hasValidToken = verifyAppNotificationToken(extractAppNotificationToken());
if (!isAdminAuthenticated() && !$hasValidToken) {
    sendJsonNotificationResponse(401, [
        'ok'            => false,
        'authenticated' => false,
        'message'       => 'Acceso denegado.',
    ]);
}

if (!isDatabaseConfigured()) {
    sendJsonNotificationResponse(500, [
        'ok'      => false,
        'message' => 'Base de datos no configurada.',
    ]);
}

$serverToday = new DateTimeImmutable('today');
$today = $serverToday;

$requestedToday = trim((string) ($_GET['today'] ?? ''));
if ($requestedToday !== '' && preg_match('/^\d{4}-\d{2}-\d{2}$/', $requestedToday)) {
    $parsedToday = DateTimeImmutable::createFromFormat('!Y-m-d', $requestedToday);
    if ($parsedToday !== false && $parsedToday->format('Y-m-d') === $requestedToday) {
        $diffDays = (int) $serverToday->diff($parsedToday)->days;
        if ($diffDays <= 1) {
            $today = $parsedToday;
        }
    }
}

$sinceIdParam = filter_var($_GET['since_id'] ?? null, FILTER_VALIDATE_INT, [
    'options' => ['min_range' => 0],
]);
$sinceId = ($sinceIdParam !== false && $sinceIdParam !== null) ? $sinceIdParam : 0;

try {
    $pdo = getDatabaseConnection();

    $latestId = (int) $pdo->query('SELECT COALESCE(MAX(idAlumno), 0) FROM alumnos')->fetchColumn();

    $newStudents = [];
    if ($sinceId > 0 && $latestId > $sinceId) {
        $newStmt = $pdo->prepare(
            'SELECT idAlumno, aloNombreCompleto, aloCarrera, aloUniversidad
             FROM alumnos
             WHERE idAlumno > :since_id
             ORDER BY idAlumno ASC
             LIMIT 25'
        );
        $newStmt->bindValue(':since_id', $sinceId, PDO::PARAM_INT);
        $newStmt->execute();

        foreach ($newStmt->fetchAll() as $row) {
            $newStudents[] = [
                'id'          => (int) $row['idAlumno'],
                'nombre'      => (string) $row['aloNombreCompleto'],
                'carrera'     => (string) $row['aloCarrera'],
                'universidad' => (string) $row['aloUniversidad'],
            ];
        }
    }

    $bdayStmt = $pdo->query(
        'SELECT idAlumno, aloNombreCompleto, aloFechaNacimiento
         FROM alumnos
         WHERE aloFechaNacimiento IS NOT NULL
         ORDER BY idAlumno ASC'
    );

    $upcomingBirthdays = [];
    foreach ($bdayStmt->fetchAll() as $row) {
        $birthIso = (string) $row['aloFechaNacimiento'];
        $daysUntil = getDaysUntilBirthday($birthIso, $today);
        if ($daysUntil === null || $daysUntil < 0 || $daysUntil > 3) {
            continue;
        }

        $upcomingBirthdays[] = [
            'id'               => (int) $row['idAlumno'],
            'nombre'           => (string) $row['aloNombreCompleto'],
            'fecha_nacimiento' => $birthIso,
            'fecha_legible'    => formatSpanishMonthDay($birthIso),
            'days_until'       => $daysUntil,
        ];
    }

    usort($upcomingBirthdays, static function (array $a, array $b): int {
        $cmp = $a['days_until'] <=> $b['days_until'];
        return $cmp !== 0 ? $cmp : ($a['id'] <=> $b['id']);
    });

    sendJsonNotificationResponse(200, [
        'ok'                 => true,
        'authenticated'      => true,
        'server_date'        => $today->format('Y-m-d'),
        'latest_id'          => $latestId,
        'new_students'       => $newStudents,
        'upcoming_birthdays' => $upcomingBirthdays,
    ]);
} catch (Throwable $e) {
    error_log('[Fundacion Taboada] Error en notificaciones.php: ' . $e->getMessage());
    $debugInfo = (defined('APP_DEBUG') && APP_DEBUG) ? ' (' . $e->getMessage() . ')' : '';
    sendJsonNotificationResponse(500, [
        'ok'      => false,
        'message' => 'Error al consultar notificaciones.' . $debugInfo,
    ]);
}
