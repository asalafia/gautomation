"""Servidor de teste, banco H2 temporário e acesso ao save, para os testes de tela."""
import glob, os, shutil, subprocess, sys, tempfile, time, urllib.request, zipfile

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "..")).replace("\\", "/")
NAME = os.path.splitext(os.path.basename(sys.argv[0]))[0] or "avulso"   # cada teste tem as suas pastas
OUT = ROOT + "/tools/uitest/out/" + NAME    # capturas e logs (apagado a cada execução)
WORK = tempfile.gettempdir().replace("\\", "/") + "/gautomation-uitest/" + NAME   # banco temporário
JAVA_HOME = os.environ.get("JAVA_HOME", "D:/tools/java/jdk-21.0.9+10")
JAVA = JAVA_HOME + "/bin/java"
JAR = (glob.glob(ROOT + "/server/target/gautomation-server-*.jar") or [None])[0]
DB = WORK + "/db/world"
PORT = int(os.environ.get("UITEST_PORT", "37371"))
URL = f"http://localhost:{PORT}/"


def fresh():
    """Começa do zero: apaga o banco temporário e as capturas anteriores."""
    if not JAR:
        raise SystemExit("Falta o jar do servidor: rode 'mvn install' antes")
    for d in (WORK, OUT):
        shutil.rmtree(d, ignore_errors=True)
        os.makedirs(d)


def h2_jar():
    path = WORK + "/h2.jar"
    if not os.path.exists(path):
        with zipfile.ZipFile(JAR) as z:
            name = next(n for n in z.namelist() if n.startswith("BOOT-INF/lib/h2-") and n.endswith(".jar"))
            with z.open(name) as src, open(path, "wb") as dst:
                shutil.copyfileobj(src, dst)
    return path


def start_server(*extra):
    log = open(OUT + "/server.log", "a", encoding="utf-8")
    p = subprocess.Popen([JAVA, "-Xms64m", "-Xmx512m", "-jar", JAR, f"--server.port={PORT}", f"--spring.datasource.url=jdbc:h2:file:{DB}", *extra],
                         cwd=ROOT, stdout=log, stderr=subprocess.STDOUT)
    for _ in range(60):
        try:
            urllib.request.urlopen(URL, timeout=1)
            return p
        except Exception:
            if p.poll() is not None:
                raise SystemExit("O servidor caiu; veja " + OUT + "/server.log")
            time.sleep(1)
    p.kill()
    raise SystemExit("O servidor não subiu em 60 s")


def stop_server(p):
    p.kill()
    p.wait()
    time.sleep(1)


def h2(sql):
    r = subprocess.run([JAVA, "-cp", h2_jar(), "org.h2.tools.Shell", "-url", f"jdbc:h2:file:{DB}",
                        "-user", "sa", "-password", "", "-sql", sql], capture_output=True, text=True)
    if r.returncode:
        raise SystemExit("H2 falhou:\n" + r.stdout + r.stderr)
    return r.stdout


def dump(path):
    """Exporta o save mais recente (JSON do WorldState) para um arquivo."""
    h2(f"SELECT FILE_WRITE(state, '{path}') FROM world_snapshot ORDER BY id DESC LIMIT 1")


def load(path):
    """Troca o save mais recente pelo JSON do arquivo (o servidor precisa estar parado)."""
    h2(f"UPDATE world_snapshot SET state = FILE_READ('{path}', 'UTF-8') WHERE id = (SELECT MAX(id) FROM world_snapshot)")
