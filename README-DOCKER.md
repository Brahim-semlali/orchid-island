# 🚀 Guide de Déploiement Docker - Orchid Island

Ce projet est entièrement conteneurisé avec **Docker** et **Docker Compose**. Il comprend :
1. 🗄️ **Base de données** : PostgreSQL 16 avec extension spatiale **PostGIS 3.4** (`orchid-db`)
2. ⚙️ **Backend** : Application Spring Boot 3.4 avec Java 17 et GeoTools (`orchid-backend`)
3. 🌐 **Frontend** : Application React servie par Nginx avec proxy API inversé (`orchid-frontend`)

---

## 🛠️ Prérequis

- **Docker Desktop** (avec Docker Compose v2+)
- Port `3000` libre (Frontend)
- Port `9091` libre (Backend)
- Port `5433` libre (PostgreSQL/PostGIS)

---

## 🚀 Démarrer l'application complète

Dans le répertoire racine du projet (`orchid-island`), exécutez :

```bash
# Compiler les images et lancer tous les conteneurs en arrière-plan
docker compose up -d --build
```

La base de données sera **automatiquement initialisée et restaurée** depuis le fichier `orchid_backup.sql` au premier lancement !

---

## 📍 Accès aux services

- 🖥️ **Frontend React** : [http://localhost:3000](http://localhost:3000)
- ⚙️ **Backend API / Swagger UI** : [http://localhost:9091/swagger-ui/index.html](http://localhost:9091/swagger-ui/index.html)
- 🏥 **Healthcheck Backend** : [http://localhost:9091/actuator/health](http://localhost:9091/actuator/health)
- 🗄️ **Base de données PostGIS** : `localhost:5433`
  - Base de données : `gateone_immo_db`
  - Utilisateur : `postgres`
  - Mot de passe : `1234`

---

## 🔍 Commandes Utiles

### Vérifier l'état des conteneurs
```bash
docker compose ps
```

### Visualiser les logs
```bash
# Tous les services
docker compose logs -f

# Backend uniquement
docker compose logs -f backend

# Frontend uniquement
docker compose logs -f frontend

# Base de données uniquement
docker compose logs -f db
```

### Arrêter et supprimer les conteneurs
```bash
# Arrêter les conteneurs
docker compose down

# Arrêter et supprimer aussi les volumes de données (remise à zéro de la BD)
docker compose down -v
```

---

## ⚙️ Variables d'environnement (`.env`)

Toutes les configurations sont centralisées dans le fichier `.env` à la racine :

```env
POSTGRES_DB=gateone_immo_db
POSTGRES_USER=postgres
POSTGRES_PASSWORD=1234
HOST_DB_PORT=5433
BACKEND_PORT=9091
FRONTEND_PORT=3000
REACT_APP_API_URL=http://localhost:9091
```
