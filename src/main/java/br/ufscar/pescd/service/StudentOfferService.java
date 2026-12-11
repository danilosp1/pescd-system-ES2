package br.ufscar.pescd.service;

import br.ufscar.pescd.dto.DocumentationForm;
import br.ufscar.pescd.dto.ReportForm;
import br.ufscar.pescd.dto.StudentEnrollmentDetailsResponse;
import br.ufscar.pescd.dto.StudentOfferSummaryResponse;
import br.ufscar.pescd.dto.UserSummaryResponse;
import br.ufscar.pescd.dto.WorkPlanForm;
import br.ufscar.pescd.entity.*;
import br.ufscar.pescd.enums.OfferStatus;
import br.ufscar.pescd.enums.StudentOfferStatus;
import br.ufscar.pescd.enums.UserRole;
import br.ufscar.pescd.repository.*;
import br.ufscar.pescd.storage.SeaweedFsStorageService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

@Service
public class StudentOfferService {

    private static final long MAX_FILE_SIZE = 5L * 1024 * 1024;

    private final OfferStudentRepository offerStudentRepository;
    private final UserRepository userRepository;
    private final WorkPlanRepository workPlanRepository;
    private final DocumentationRepository documentationRepository;
    private final ReportRepository reportRepository;
    private final StatusChangeLogRepository statusChangeLogRepository;
    private final OfferApiMapper offerApiMapper;
    private final SeaweedFsStorageService storageService;

    public StudentOfferService(
            OfferStudentRepository offerStudentRepository,
            UserRepository userRepository,
            WorkPlanRepository workPlanRepository,
            DocumentationRepository documentationRepository,
            ReportRepository reportRepository,
            StatusChangeLogRepository statusChangeLogRepository,
            OfferApiMapper offerApiMapper,
            SeaweedFsStorageService storageService) {
        this.offerStudentRepository = offerStudentRepository;
        this.userRepository = userRepository;
        this.workPlanRepository = workPlanRepository;
        this.documentationRepository = documentationRepository;
        this.reportRepository = reportRepository;
        this.statusChangeLogRepository = statusChangeLogRepository;
        this.offerApiMapper = offerApiMapper;
        this.storageService = storageService;
    }

    // ------------------------------------------------------------------------
    // AL.01 a AL.04 - métodos que expõem o fluxo do aluno como REST API.
    // ------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<StudentOfferSummaryResponse> listEnrollmentsForApi(String username) {
        return findStudentEnrollments(username).stream()
                .map(offerApiMapper::toStudentOfferSummary)
                .toList();
    }

    @Transactional(readOnly = true)
    public StudentEnrollmentDetailsResponse getEnrollmentDetailsForApi(Long offerStudentId, String username) {
        OfferStudent enrollment = getEnrollment(offerStudentId, username);
        return offerApiMapper.toStudentEnrollmentDetails(enrollment);
    }

    @Transactional(readOnly = true)
    public List<UserSummaryResponse> listProfessorsForApi() {
        return listProfessors().stream()
                .map(offerApiMapper::toUserSummary)
                .toList();
    }

    @Transactional
    public StudentEnrollmentDetailsResponse submitWorkPlanForApi(Long offerStudentId, String username,
            WorkPlanForm form) {
        submitWorkPlan(offerStudentId, username, form);
        return getEnrollmentDetailsForApi(offerStudentId, username);
    }

    @Transactional
    public StudentEnrollmentDetailsResponse submitDocumentationForApi(Long offerStudentId, String username,
            DocumentationForm form) {
        submitDocumentation(offerStudentId, username, form);
        return getEnrollmentDetailsForApi(offerStudentId, username);
    }

    @Transactional
    public StudentEnrollmentDetailsResponse submitReportForApi(Long offerStudentId, String username, ReportForm form) {
        submitReport(offerStudentId, username, form);
        return getEnrollmentDetailsForApi(offerStudentId, username);
    }

    @Transactional(readOnly = true)
    public List<OfferStudent> findStudentEnrollments(String username) {
        User student = getStudent(username);
        return offerStudentRepository.findByStudent(student);
    }

    @Transactional(readOnly = true)
    public OfferStudent getEnrollment(Long offerStudentId, String username) {
        return requireStudentEnrollment(offerStudentRepository.findById(offerStudentId), username);
    }

    private OfferStudent requireStudentEnrollment(Optional<OfferStudent> result, String username) {
        OfferStudent enrollment = result
                .orElseThrow(() -> new IllegalArgumentException("Inscrição não encontrada."));

        if (!enrollment.getStudent().getUsername().equals(username)) {
            throw new IllegalArgumentException("Esta inscrição não pertence ao aluno logado.");
        }
        return enrollment;
    }

    @Transactional(readOnly = true)
    public List<User> listProfessors() {
        return userRepository.findByRole(UserRole.PROFESSOR);
    }

    @Transactional(readOnly = true)
    public WorkPlan getWorkPlan(OfferStudent enrollment) {
        return workPlanRepository.findByOfferStudent(enrollment).orElse(null);
    }

    @Transactional(readOnly = true)
    public Documentation getDocumentation(OfferStudent enrollment) {
        return documentationRepository.findByOfferStudent(enrollment).orElse(null);
    }

    @Transactional(readOnly = true)
    public Report getReport(OfferStudent enrollment) {
        return reportRepository.findByOfferStudent(enrollment).orElse(null);
    }

    @Transactional(readOnly = true)
    public List<StatusChangeLog> getStatusLogs(OfferStudent enrollment) {
        return statusChangeLogRepository.findByOfferStudentOrderByChangedAtAsc(enrollment);
    }

    @Transactional
    public void submitWorkPlan(Long offerStudentId, String username, WorkPlanForm form) {
        OfferStudent enrollment = getEnrollment(offerStudentId, username);
        requireOfferInProgress(enrollment);
        requireStatus(enrollment, StudentOfferStatus.NAO_ENVIADO);

        User supervisor = userRepository.findById(form.getSupervisorId())
                .filter(user -> user.getRole() == UserRole.PROFESSOR)
                .orElseThrow(() -> new IllegalArgumentException("Professor supervisor inválido."));

        byte[] content = readPdf(form.getFile());

        WorkPlan workPlan = workPlanRepository.findByOfferStudent(enrollment).orElseGet(WorkPlan::new);
        storageService.delete(workPlan.getFileFid());
        workPlan.setOfferStudent(enrollment);
        workPlan.setDisciplineCode(form.getDisciplineCode());
        workPlan.setDisciplineName(form.getDisciplineName());
        workPlan.setDisciplineCourse(form.getDisciplineCourse());
        workPlan.setFileName(form.getFile().getOriginalFilename());
        workPlan.setContentType(form.getFile().getContentType());
        workPlan.setFileFid(storageService.store(content, form.getFile().getOriginalFilename(),
                form.getFile().getContentType()));
        workPlanRepository.save(workPlan);

        enrollment.setSupervisor(supervisor);
        changeStatus(enrollment, StudentOfferStatus.PLANO_ENVIADO, "Plano de trabalho enviado");
    }

    @Transactional
    public void submitDocumentation(Long offerStudentId, String username, DocumentationForm form) {
        OfferStudent enrollment = getEnrollment(offerStudentId, username);
        requireOfferInProgress(enrollment);
        requireStatus(enrollment, StudentOfferStatus.NAO_ENVIADO);

        byte[] content = readPdf(form.getFile());

        Documentation documentation = documentationRepository.findByOfferStudent(enrollment)
                .orElseGet(Documentation::new);
        storageService.delete(documentation.getFileFid());
        documentation.setOfferStudent(enrollment);
        documentation.setInstitutionName(form.getInstitutionName());
        documentation.setDisciplineName(form.getDisciplineName());
        documentation.setDisciplineCourse(form.getDisciplineCourse());
        documentation.setWorkloadHours(form.getWorkloadHours());
        documentation.setFileName(form.getFile().getOriginalFilename());
        documentation.setContentType(form.getFile().getContentType());
        documentation.setFileFid(storageService.store(content, form.getFile().getOriginalFilename(),
                form.getFile().getContentType()));
        documentationRepository.save(documentation);

        changeStatus(enrollment, StudentOfferStatus.DOCUMENTACAO_ENVIADA, "Documentação enviada");
    }

    /**
     * N-3: Envia (ou reenvia, após reprovação) o relatório final do aluno em PDF.
     * Trava a inscrição contra envios concorrentes, valida oferta e status,
     * substitui o arquivo com limpeza segura pós-transação e limpa a avaliação
     * anterior.
     */
    @Transactional
    public void submitReport(Long offerStudentId, String username, ReportForm form) {
        // N-3: mutex pessimista que tranca a inscrição e confirma que ela pertence ao aluno.
        OfferStudent enrollment = requireStudentEnrollment(
                offerStudentRepository.findForUpdateById(offerStudentId), username);
        requireOfferInProgress(enrollment);

        // N-3: identifica o reenvio pelo status RELATORIO_REPROVADO.
        boolean resubmission = enrollment.getStatus() == StudentOfferStatus.RELATORIO_REPROVADO;
        // N-3: exige plano aprovado quando for o primeiro envio.
        if (!resubmission) {
            requireStatus(enrollment, StudentOfferStatus.PLANO_APROVADO);
        }

        byte[] content = readPdf(form.getFile());

        Report report = reportRepository.findByOfferStudent(enrollment).orElseGet(Report::new);
        // N-3: guarda a referência do PDF anterior para a limpeza após a transação.
        String previousFid = report.getFileFid();
        // N-3: armazena o novo PDF no SeaweedFS e obtém sua referência.
        String newFid = storageService.store(content, form.getFile().getOriginalFilename(),
                form.getFile().getContentType());
        // N-3: agenda a remoção de um dos PDFs conforme o resultado da transação.
        scheduleReportFileCleanup(previousFid, newFid);

        report.setOfferStudent(enrollment);
        report.setFrequency(form.getFrequency());
        report.setFileName(form.getFile().getOriginalFilename());
        report.setContentType(form.getFile().getContentType());
        // N-3: aponta o relatório para o arquivo recém-armazenado.
        report.setFileFid(newFid);
        // N-3: registra a data e a hora desta entrega.
        report.setSubmittedAt(LocalDateTime.now());
        // N-3: limpa o parecer da versão anterior.
        report.setSupervisorParecer(null);
        // N-3: limpa a frequência que o supervisor havia confirmado.
        report.setSupervisorFrequencia(null);
        // N-3: limpa a sugestão de nota da versão anterior.
        report.setSupervisorNotaSugestao(null);
        // N-3: limpa a data de aprovação para começar uma nova avaliação.
        report.setSupervisorApprovedAt(null);
        reportRepository.save(report);

        // N-3: volta a Relatório enviado e diferencia envio e reenvio no histórico.
        changeStatus(enrollment, StudentOfferStatus.RELATORIO_ENVIADO,
                resubmission ? "Relatório final reenviado" : "Relatório final enviado");
    }

    // N-3: mantém o PDF anterior disponível até o banco confirmar a nova referência.
    private void scheduleReportFileCleanup(String previousFid, String newFid) {
        // N-3: preserva o arquivo quando as duas referências apontam para o mesmo PDF.
        if (Objects.equals(previousFid, newFid)) {
            return;
        }

        // N-3: registra as ações de limpeza na transação atual.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                // N-3: verifica se já havia um PDF, pois o primeiro envio pode não ter um.
                if (previousFid != null) {
                    // N-3: remove o PDF anterior após a confirmação do banco.
                    storageService.delete(previousFid);
                }
            }

            @Override
            public void afterCompletion(int status) {
                // N-3: verifica se o banco desfez a gravação da nova referência.
                if (status == STATUS_ROLLED_BACK) {
                    // N-3: remove o PDF novo para evitar um arquivo sem referência.
                    storageService.delete(newFid);
                }
            }
        });
    }

    private void changeStatus(OfferStudent enrollment, StudentOfferStatus newStatus, String description) {
        StatusChangeLog log = new StatusChangeLog();
        log.setOfferStudent(enrollment);
        log.setPreviousStatus(enrollment.getStatus());
        log.setNewStatus(newStatus);
        log.setDescription(description);
        statusChangeLogRepository.save(log);

        enrollment.setStatus(newStatus);
        offerStudentRepository.save(enrollment);
    }

    private void requireOfferInProgress(OfferStudent enrollment) {
        if (enrollment.getOffer().getStatus() != OfferStatus.EM_ANDAMENTO) {
            throw new IllegalArgumentException("Esta ação só é permitida em ofertas em andamento.");
        }
    }

    private void requireStatus(OfferStudent enrollment, StudentOfferStatus expected) {
        if (enrollment.getStatus() != expected) {
            throw new IllegalArgumentException(
                    "Ação indisponível: o status atual é \"" + enrollment.getStatus().getDisplayName() + "\".");
        }
    }

    private byte[] readPdf(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("O arquivo é obrigatório.");
        }
        if (file.getSize() > MAX_FILE_SIZE) {
            throw new IllegalArgumentException("O arquivo deve ter no máximo 5 MB.");
        }
        String contentType = file.getContentType();
        String name = file.getOriginalFilename();
        boolean isPdf = "application/pdf".equalsIgnoreCase(contentType)
                || (name != null && name.toLowerCase().endsWith(".pdf"));
        if (!isPdf) {
            throw new IllegalArgumentException("O arquivo deve estar no formato PDF.");
        }
        try {
            return file.getBytes();
        } catch (IOException ex) {
            throw new IllegalArgumentException("Não foi possível ler o arquivo enviado.", ex);
        }
    }

    private User getStudent(String username) {
        return userRepository.findByUsername(username)
                .orElseThrow(() -> new IllegalArgumentException("Aluno não encontrado."));
    }
}
