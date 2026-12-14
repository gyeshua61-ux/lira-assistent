  async function runVisual(files, report) {
    const visualFiles = files.filter(
      entry => entry.kind === 'visual'
    );

    if (!visualFiles.length) {
      return {
        status: 'review',
        primaryStatus: 'review',
        secondaryStatus: 'review',
        categories: ['VISUAL_ARTIFACTS_MISSING']
      };
    }

    if (!visualAnalyzer) {
      return {
        status: 'review',
        primaryStatus: 'review',
        secondaryStatus: 'review',
        categories: ['VISUAL_ANALYZER_NOT_CONFIGURED']
      };
    }

    if (!secondaryVisualAnalyzer) {
      return {
        status: 'review',
        primaryStatus: 'review',
        secondaryStatus: 'review',
        categories: [
          'SECONDARY_VISUAL_ANALYZER_NOT_CONFIGURED'
        ]
      };
    }

    const primaryResults = [];
    const secondaryResults = [];

    for (const item of visualFiles) {
      const context = {
        sha256: report.sha256,
        streamIndex: item.streamIndex,
        metadata: report.metadata
      };

      // Primera comprobación: OpenShield.
      const primaryRaw = await visualAnalyzer(
        item.file.path,
        context
      );

      const primary = normalizeAnalyzerResult(
        primaryRaw,
        'visual primario'
      );

      primaryResults.push(primary);

      const possibleMinor = primary.categories.some(
        category =>
          category === 'POSSIBLE_MINOR_CONTENT_REVIEW'
      );

      // Protección: no enviar imágenes con posible
      // presencia de menores al segundo proveedor.
      if (possibleMinor) {
        secondaryResults.push({
          status: 'review',
          categories: [
            'SECONDARY_SKIPPED_POSSIBLE_MINOR_CONTENT'
          ]
        });

        continue;
      }

      // Un rechazo del primer proveedor tampoco necesita
      // una segunda transmisión de ese mismo fotograma.
      if (primary.status === 'failed') {
        secondaryResults.push({
          status: 'review',
          categories: [
            'SECONDARY_SKIPPED_PRIMARY_REJECTION'
          ]
        });

        continue;
      }

      // Solo se llega aquí si el primer proveedor
      // no detectó posible presencia de menores
      // ni rechazó el contenido.
      const secondaryRaw = await secondaryVisualAnalyzer(
        item.file.path,
        context
      );

      const secondary = normalizeAnalyzerResult(
        secondaryRaw,
        'visual secundario'
      );

      secondaryResults.push(secondary);
    }

    const primaryStatus = combineResults(
      primaryResults
    );

    const secondaryStatus = combineResults(
      secondaryResults
    );

    const combinedStatus = combineResults([
      { status: primaryStatus },
      { status: secondaryStatus }
    ]);

    return {
      status: combinedStatus,
      primaryStatus,
      secondaryStatus,
      categories: [
        ...primaryResults.flatMap(
          item => item.categories
        ),
        ...secondaryResults.flatMap(
          item => item.categories
        )
      ].slice(0, MAX_CATEGORIES)
    };
  }
