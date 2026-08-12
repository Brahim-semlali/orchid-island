# 🏝️ Project Orchid Island - Guide Complet & Installation Docker

Ce projet est une application web complète (Système d'Information Géographique / Gestion Immobilière) composée d'une base de données géospatiale PostGIS, d'un Backend Spring Boot 3 et d'un Frontend React.

---

## 📦 1. Comment préparer le fichier ZIP à envoyer à votre ami

Avant d'envoyer le projet par email ou WeTransfer/Google Drive, il est fortement recommandé de **nettoyer les dossiers temporaires et générés** pour réduire la taille du fichier ZIP de **+1 Go à environ 60 Mo**.

### 🧹 Dossiers/Fichiers à EXCLURE ou SUPPRIMER avant de compresser :
- ❌ `orchid-frontend/node_modules/` (Dépendances Node.js)
- ❌ `orchid-frontend/build/` (Fichiers de build Frontend)
- ❌ `orchid-Backend/target/` (Fichiers compilés Java / JAR)
- ❌ `.git/` (Historique Git si non nécessaire)
- ❌ `.idea/` ou `.vscode/` (Configuration IDE)

---

### 💻 Option A : Nettoyage en ligne de commande (Recommandé)

#### Sur Windows (PowerShell) :
```powershell
# Placez-vous à la racine du projet orchid-island
Remove-Item -Recurse -Force .\orchid-frontend\node_modules -ErrorAction SilentlyContinue
Remove-Item -Recurse -Force .\orchid-frontend\build -ErrorAction SilentlyContinue
Remove-Item -Recurse -Force .\orchid-Backend\target -ErrorAction SilentlyContinue

# Compresser le dossier en ZIP
Compress-Archive -Path * -DestinationPath ..\orchid-island-complete.zip -Force
```

#### Sur Linux / macOS (Terminal) :
```bash
# Supprimer les dossiers lourds
rm -rf orchid-frontend/node_modules orchid-frontend/build orchid-Backend/target

# Compresser le dossier en ZIP (en excluant .git et .idea)
zip -r ../orchid-island-complete.zip . -x "*.git*" "*.idea*"
```

---

## 🚀 2. Guide d'installation avec Docker (Pour l'ami qui reçoit le projet)

L'application est **100% conteneurisée**. Tout s'installe et démarre automatiquement en **une seule commande** !

### 🛠️ Prérequis
1. **Docker Desktop** doit être installé et démarré sur votre machine.
   - 📥 Télécharger Docker Desktop : [https://www.docker.com/products/docker-desktop/](https://www.docker.com/products/docker-desktop/)
2. Assurez-vous que les ports suivants sont libres sur votre PC :
   - `3000` (Frontend Web)
   - `9091` (Backend API Java)
   - `5433` (Base de données PostgreSQL/PostGIS)

---

### 📥 Étape 1 : Extraire l'archive ZIP
Décompressez le fichier `orchid-island.zip` dans le dossier de votre choix et ouvrez un terminal dans le dossier décompressé.

```bash
cd path/to/orchid-island
```

---

### ⚡ Étape 2 : Lancer l'application avec Docker Compose
Exécutez la commande suivante dans le terminal :

```bash
docker compose up -d --build
```

> **Que se passe-t-il pendant cette commande ?**
> 1. 🗄️ **Base de données (`orchid-db`)** : Démarre un conteneur PostgreSQL 16 avec PostGIS 3.4 et **importe automatiquement la base de données** depuis `orchid_backup.sql.gz`.
> 2. ⚙️ **Backend (`orchid-backend`)** : Compile le code Java avec Maven 3.9 et lance l'API Spring Boot sur le port 9091.
> 3. 🌐 **Frontend (`orchid-frontend`)** : Installe les dépendances Node, génère la version de production React et la sert avec Nginx sur le port 3000.

---

### 🌐 3. Accès aux Services

Une fois la commande terminée (attendre 1 à 2 minutes pour la première compilation) :

| Service | Description | URL / Adresse |
| :--- | :--- | :--- |
| 🖥️ **Frontend React** | Interface Utilisateur Web | [http://localhost:3000](http://localhost:3000) |
| ⚙️ **Backend API (Swagger)** | Documentation API Interactive | [http://localhost:9091/swagger-ui/index.html](http://localhost:9091/swagger-ui/index.html) |
| 🏥 **Healthcheck Backend** | Vérification de l'état de l'API | [http://localhost:9091/actuator/health](http://localhost:9091/actuator/health) |
| 🗄️ **PostgreSQL / PostGIS** | Base de données | `localhost:5433` (User: `postgres`, Pass: `1234`, DB: `gateone_immo_db`) |

---

## 🔍 4. Commandes de gestion utiles

### 📊 Vérifier que tous les conteneurs tournent
```bash
docker compose ps
```
Tous les conteneurs (`orchid-db`, `orchid-backend`, `orchid-frontend`) doivent afficher l'état `Up` ou `running`.

---

### 📜 Consulter les logs en direct
```bash
# Logs de tous les services
docker compose logs -f

# Logs du Backend Spring Boot uniquement
docker compose logs -f backend

# Logs du Frontend Nginx uniquement
docker compose logs -f frontend

# Logs de la base de données uniquement
docker compose logs -f db
```

---

### ⏹️ Arrêter l'application
```bash
# Arrêter les conteneurs sans supprimer les données enregistrées
docker compose down
```

---

### 🔄 Réinitialiser complètement l'application (Reset DB)
Si vous voulez réinitialiser la base de données avec les données d'origine :
```bash
# Arrêter et supprimer les volumes de données
docker compose down -v

# Redémarrer (la base se réinitialisera avec orchid_backup.sql)
docker compose up -d
```

---

## 🛠️ 5. Dépannage (Troubleshooting)

#### 🔴 Erreur : "Port is already allocated" (Port déjà utilisé)
Si le port 3000, 9091 ou 5433 est utilisé par un autre programme sur votre machine, modifiez le fichier `.env` à la racine du projet :
```env
HOST_DB_PORT=5434
BACKEND_PORT=9092
FRONTEND_PORT=3001
```

#### 🔴 Le Backend ne se connecte pas à la base de données
Le conteneur backend attend automatiquement que la base de données soit prêtre (healthcheck). Si besoin, relancez le backend :
```bash
docker compose restart backend
```
