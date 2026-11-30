export interface Student {
  id: string;
  matricule: string;
  cin: string;
  firstName: string;
  lastName: string;
  email: string;
  phone: string;
  branch: string;
  level: string;
  status: 'Inscrit' | 'En attente' | 'Diplômé';
  gpa: number;
  creditsAcquired: number;
  eligibilityStatus: 'VALIDE' | 'EN_ATTENTE' | 'SUSPENDU';
  eligibilityReason?: string;
  photoUrl: string;
}

/**
 * Course model — fields align with Academic Service API responses.
 * Alias fields are kept for HTML templates using either legacy name.
 */
export interface Course {
  id: string;
  code: string;
  // Primary name fields — components use `name`; API may return `title`
  name?: string;
  title?: string;
  credits: number;
  // Department / classification
  department?: string;
  semester: string;
  // Instructor — components use `professor`; API may return `teacher`
  professor?: string;
  teacher?: string;
  // Location — components use `schedule`; API may return `room`
  room?: string;
  schedule?: string;
  scheduleTime?: string;
  enrolledCount: number;
  maxCapacity: number;
  description: string;
  isEnrolled?: boolean;
}

export interface TimetableEntry {
  id: string;
  day: 'Lundi' | 'Mardi' | 'Mercredi' | 'Jeudi' | 'Vendredi' | 'Samedi' | 'Non planifié';
  timeSlot: string;
  courseCode: string;
  courseTitle: string;
  teacher: string;
  room: string;
  group: string;
  type: 'Cours' | 'TD' | 'TP';
  color: string;
}

/**
 * GradeRecord — unified model for API responses.
 * Components map `courseTitle`, `examScore`, `dsScore`, `finalScore`, `status: 'Admis'|...`
 * and API fields `courseCode`, `courseName`, `grade`, `session`, `status: 'Validé'|...`
 */
export interface GradeRecord {
  // Display fields used by result tables
  id?: string;
  studentId?: string;
  studentName?: string;
  matricule?: string;
  courseTitle?: string;
  examScore?: number;
  dsScore?: number;
  tpScore?: number;
  finalScore?: number;

  // API-mapped fields used by academic.component.ts
  courseCode?: string;
  courseName?: string;
  credits?: number;
  grade?: number;
  session?: string;

  // Status — both sets of values allowed
  status: 'Admis' | 'Rattrapage' | 'Non Validé' | 'Validé';
}

export interface Room {
  id: string;
  code: string;
  name: string;
  type: 'Amphithéâtre' | 'Labo Informatique' | 'Salle de Cours' | 'Salle de Conférence' | 'Non renseigné';
  capacity: number;
  floor: string;
  equipment: string[];
  status: 'DISPONIBLE' | 'OCCUPE';
  currentBooking?: string;
}

export interface RoomReservation {
  id: string;
  roomId: string;
  roomName: string;
  bookedBy: string;
  role: 'Enseignant' | 'Administration' | 'Club Étudiant';
  purpose: string;
  date: string;
  startTime: string;
  endTime: string;
  status: 'CONFIRME' | 'EN_COURS';
}

export interface Exam {
  id: string;
  code: string;
  title: string;
  courseCode: string;
  date: string;
  startTime: string;
  durationMinutes: number;
  room: string;
  supervisor: string;
  totalQuestions: number;
  status: 'A_VENIR' | 'EN_COURS' | 'TERMINE';
  avgScore?: number;
  /** Barème renvoyé par /api/v1/academic/exams (maxGrade). */
  maxScore?: number;
}

export interface ExamQuestion {
  id: number;
  text: string;
  options: string[];
  correctAnswer: number;
  selectedAnswer?: number;
  theme: string;
  explanation: string;
  maxPoints?: number;
}

export interface ExamSubmissionResult {
  examId: string;
  examTitle: string;
  studentName: string;
  matricule: string;
  totalQuestions: number;
  correctAnswers: number;
  score: number; // out of 20
  percentage: number;
  status: 'Réussi' | 'Échoué';
  submittedAt: string;
}

export interface OfficialCertificateRequest {
  id: string;
  referenceNumber: string;
  studentId: string;
  studentName: string;
  studentCin: string;
  matricule: string;
  branch: string;
  level: string;
  documentType: 'Attestation de Réussite' | 'Certificat de Scolarité' | 'Relevé de Notes Officiel' | 'Attestation d\'Inscription';
  dateRequested: string;
  status: 'DÉLIVRÉ' | 'VALIDÉ' | 'EN ATTENTE';
  academicYear: string;
  deliveryFormat: 'PDF Officiel avec Signature & Cachet' | 'Version Papier';
  qrVerificationUrl: string;
}

export type UserRole = 'student' | 'teacher' | 'admin';
